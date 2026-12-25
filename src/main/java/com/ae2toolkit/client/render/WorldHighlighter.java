package com.ae2toolkit.client.render;

import com.ae2toolkit.network.HighlightPayload;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 通用客户端世界高亮、BFS 路径粒子引导、端点贝塞尔连线与屏幕 HUD 方向提示组件。
 * 供 T08（网络体检定位）、T12（卡单诊断）与 T14（P2P 通道可视化）共同复用。
 * 仅限客户端使用。
 */
public final class WorldHighlighter {
    private static final WorldHighlighter INSTANCE = new WorldHighlighter();

    private static final int DEFAULT_DURATION_SECONDS = HighlightPayload.DEFAULT_DURATION_SECONDS;
    private static final int MIN_DURATION_SECONDS = 1;
    private static final int MAX_DURATION_SECONDS = 300;
    private static final float BOX_EXPAND = 0.015F;
    private static final int BEZIER_SEGMENTS = 16;
    private static final int MAX_PARTICLES_PER_BURST = 12;
    private static final double PARTICLE_RANGE_SQ = 64.0 * 64.0;
    private static final int MAX_HUD_PILLS = 4;
    private static final double HUD_CONE_COS = Math.cos(Math.toRadians(55.0));
    private static final String[] DIRECTION_ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    /**
     * 单个高亮方块/线缆部件目标。
     */
    public record HighlightTarget(
            ResourceLocation dimension,
            BlockPos pos,
            @Nullable Direction side,
            int colorArgb,
            String label
    ) {
        public HighlightTarget {
            Objects.requireNonNull(dimension, "dimension");
            pos = Objects.requireNonNull(pos, "pos").immutable();
            label = label == null ? "" : label;
        }
    }

    /**
     * 一对多端点连线组（例如 P2P 输入到多个输出端点）。
     */
    public record LinkGroup(
            ResourceLocation dimension,
            BlockPos from,
            List<BlockPos> to,
            int colorArgb,
            boolean dashedForUnloaded
    ) {
        public LinkGroup {
            Objects.requireNonNull(dimension, "dimension");
            from = Objects.requireNonNull(from, "from").immutable();
            to = to == null ? List.of() : to.stream().map(BlockPos::immutable).toList();
        }
    }

    private final List<HighlightTarget> targets = new ArrayList<>();
    private @Nullable ResourceLocation pathDimension;
    private final List<BlockPos> path = new ArrayList<>();
    private int pathColorArgb = 0xFF7B68EE;
    private boolean pathTruncated = false;
    private final List<LinkGroup> links = new ArrayList<>();
    private long expireAtMillis = 0L;
    private int tickCounter = 0;

    private WorldHighlighter() {
    }

    public static WorldHighlighter getInstance() {
        return INSTANCE;
    }

    /**
     * 高亮指定目标列表（默认 30 秒，若再次传入完全相同的单目标则自动取消高亮）。
     */
    public void highlightBlocks(List<HighlightTarget> targets) {
        highlightBlocks(targets, DEFAULT_DURATION_SECONDS, true);
    }

    /**
     * 高亮指定目标列表，可控制持续时长及相同单目标是否切换关闭。
     */
    public void highlightBlocks(List<HighlightTarget> targets, int durationSeconds, boolean toggleIfSame) {
        if (targets == null || targets.isEmpty()) {
            clear();
            return;
        }
        if (toggleIfSame && isIdenticalSingleTarget(targets)) {
            clear();
            return;
        }
        this.targets.clear();
        this.targets.addAll(targets);
        this.pathDimension = null;
        this.path.clear();
        this.pathTruncated = false;
        this.links.clear();
        this.expireAtMillis = computeExpireAt(durationSeconds);
        this.tickCounter = 0;
    }

    /**
     * 在现有高亮基础上追加目标（同维度同坐标同朝向自动更新覆盖）并延长有效时间。
     */
    public void addTargets(List<HighlightTarget> newTargets, int durationSeconds) {
        if (newTargets == null || newTargets.isEmpty()) {
            return;
        }
        for (HighlightTarget incoming : newTargets) {
            boolean replaced = false;
            for (int i = 0; i < this.targets.size(); i++) {
                HighlightTarget existing = this.targets.get(i);
                if (sameTargetLocation(existing, incoming)) {
                    this.targets.set(i, incoming);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                this.targets.add(incoming);
            }
        }
        long candidateExpire = computeExpireAt(durationSeconds);
        this.expireAtMillis = Math.max(this.expireAtMillis, candidateExpire);
    }

    /**
     * 显示一条 BFS 折线路径及沿路径流动的粒子引导。
     */
    public void showPath(ResourceLocation dimension, List<BlockPos> points, int colorArgb, boolean truncated) {
        this.pathDimension = dimension;
        this.path.clear();
        if (points != null) {
            for (BlockPos bp : points) {
                this.path.add(bp.immutable());
            }
        }
        this.pathColorArgb = colorArgb;
        this.pathTruncated = truncated;
        ensureActiveTtl();
    }

    /**
     * 显示一组从源端点指向多个目标端点的贝塞尔弧线（支持未加载区块虚线绘制）。
     */
    public void showLinks(
            ResourceLocation dimension,
            BlockPos from,
            List<BlockPos> to,
            int colorArgb,
            boolean dashedForUnloaded
    ) {
        if (dimension == null || from == null || to == null || to.isEmpty()) {
            return;
        }
        LinkGroup incoming = new LinkGroup(dimension, from, to, colorArgb, dashedForUnloaded);
        for (int i = 0; i < this.links.size(); i++) {
            LinkGroup existing = this.links.get(i);
            if (existing.dimension().equals(dimension) && existing.from().equals(incoming.from())) {
                this.links.set(i, incoming);
                ensureActiveTtl();
                return;
            }
        }
        this.links.add(incoming);
        ensureActiveTtl();
    }

    /**
     * 处理服务端下发的 HighlightPayload（SET / ADD / CLEAR）。
     */
    public void applyPayload(HighlightPayload payload) {
        if (payload == null) {
            return;
        }
        if (payload.action() == HighlightPayload.Action.CLEAR) {
            clear();
            return;
        }

        List<HighlightTarget> incomingTargets = new ArrayList<>(payload.targets().size());
        for (HighlightPayload.Target t : payload.targets()) {
            incomingTargets.add(new HighlightTarget(
                    t.dimension(),
                    t.pos(),
                    t.side(),
                    t.colorArgb(),
                    t.label()
            ));
        }

        List<LinkGroup> incomingLinks = new ArrayList<>(payload.links().size());
        for (HighlightPayload.Link l : payload.links()) {
            incomingLinks.add(new LinkGroup(
                    l.dimension(),
                    l.from(),
                    l.to(),
                    l.colorArgb(),
                    l.dashedForUnloaded()
            ));
        }

        if (payload.action() == HighlightPayload.Action.SET) {
            if (incomingTargets.isEmpty() && payload.path().isEmpty() && incomingLinks.isEmpty()) {
                clear();
                return;
            }
            // 同一单目标再次触发 SET 时自动切换关闭并提示玩家
            if (incomingLinks.isEmpty() && isIdenticalSingleTarget(incomingTargets)) {
                clear();
                notifyClient(Component.translatable("ae2toolkit.highlight.cleared").withStyle(ChatFormatting.GRAY));
                return;
            }

            this.targets.clear();
            this.targets.addAll(incomingTargets);
            this.pathDimension = payload.path().isEmpty() ? null : payload.pathDimension();
            this.path.clear();
            for (BlockPos bp : payload.path()) {
                this.path.add(bp.immutable());
            }
            this.pathColorArgb = payload.pathColorArgb();
            this.pathTruncated = payload.pathTruncated();
            this.links.clear();
            this.links.addAll(incomingLinks);
            this.expireAtMillis = computeExpireAt(payload.durationSeconds());
            this.tickCounter = 0;

            notifyIfFarOrCrossDimension(incomingTargets);
        } else if (payload.action() == HighlightPayload.Action.ADD) {
            addTargets(incomingTargets, payload.durationSeconds());
            if (!payload.path().isEmpty()) {
                showPath(payload.pathDimension(), payload.path(), payload.pathColorArgb(), payload.pathTruncated());
            }
            for (LinkGroup link : incomingLinks) {
                showLinks(link.dimension(), link.from(), link.to(), link.colorArgb(), link.dashedForUnloaded());
            }
            this.expireAtMillis = Math.max(this.expireAtMillis, computeExpireAt(payload.durationSeconds()));

            notifyIfFarOrCrossDimension(incomingTargets);
        }
    }

    /**
     * 清空所有高亮目标、路径与连线。
     */
    public void clear() {
        this.targets.clear();
        this.pathDimension = null;
        this.path.clear();
        this.pathTruncated = false;
        this.links.clear();
        this.expireAtMillis = 0L;
        this.tickCounter = 0;
    }

    /**
     * 当前是否存在未过期的活跃高亮内容。
     */
    public boolean isActive() {
        return this.expireAtMillis > System.currentTimeMillis()
                && (!this.targets.isEmpty() || !this.path.isEmpty() || !this.links.isEmpty());
    }

    /**
     * 在 RenderLevelStageEvent.Stage.AFTER_LEVEL 渲染 3D 高亮框、路径折线与贝塞尔连线。
     */
    public void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !isActive()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        ResourceLocation currentDim = minecraft.level.dimension().location();
        if (!hasRenderableInDimension(currentDim)) {
            return;
        }

        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        Quaternionf rot = new Quaternionf(event.getCamera().rotation());
        rot.invert();

        poseStack.pushPose();
        poseStack.mulPose(rot);
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();
        PoseStack.Pose pose = poseStack.last();
        Matrix4f posMat = pose.pose();
        double pulse = 0.65 + 0.35 * Math.sin(System.currentTimeMillis() / 220.0);

        // 注意：MC 1.21 BufferSource 对非 fixedBuffers 的自定义 RenderType 共享同一个 ByteBufferBuilder，
        // 每次 getBuffer(新类型) 会立即 flush 上一个类型，因此必须按 RenderType 分趟写入顶点。

        // 第 1 趟：目标方块半透明面高亮
        VertexConsumer faceConsumer = buffer.getBuffer(HighlightRenderTypes.getFaceOverlay());
        for (HighlightTarget target : this.targets) {
            if (currentDim.equals(target.dimension())) {
                renderTargetFaces(target, posMat, faceConsumer, pulse);
            }
        }

        // 第 2 趟：透墙弱光线段（目标线框 + BFS 路径 + 端点贝塞尔连线）
        VertexConsumer occludedLineConsumer = buffer.getBuffer(HighlightRenderTypes.getLineOccluded());
        renderAllLines(minecraft, currentDim, pose, occludedLineConsumer, pulse, true);

        // 第 3 趟：正常可见线段（目标线框 + BFS 路径 + 端点贝塞尔连线）
        VertexConsumer visibleLineConsumer = buffer.getBuffer(HighlightRenderTypes.getLineVisible());
        renderAllLines(minecraft, currentDim, pose, visibleLineConsumer, pulse, false);

        poseStack.popPose();
        buffer.endBatch(HighlightRenderTypes.getFaceOverlay());
        buffer.endBatch(HighlightRenderTypes.getLineOccluded());
        buffer.endBatch(HighlightRenderTypes.getLineVisible());
    }

    /**
     * 客户端每 tick 维护 TTL 并在路径上周期性生成指向目标的引导粒子。
     */
    public void onClientTick(ClientTickEvent.Post event) {
        if (!isActive()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || System.currentTimeMillis() >= this.expireAtMillis) {
            clear();
            return;
        }
        this.tickCounter++;
        if (this.tickCounter % 10 != 0) {
            return;
        }
        if (minecraft.player == null
                || this.path.size() < 2
                || this.pathDimension == null
                || !this.pathDimension.equals(minecraft.level.dimension().location())) {
            return;
        }

        Vec3 playerPos = minecraft.player.position();
        List<Integer> nearbySegments = new ArrayList<>();
        for (int i = 0; i < this.path.size() - 1; i++) {
            BlockPos a = this.path.get(i);
            BlockPos b = this.path.get(i + 1);
            double distA = playerPos.distanceToSqr(a.getX() + 0.5, a.getY() + 0.5, a.getZ() + 0.5);
            double distB = playerPos.distanceToSqr(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5);
            if (distA <= PARTICLE_RANGE_SQ || distB <= PARTICLE_RANGE_SQ) {
                nearbySegments.add(i);
            }
        }
        if (nearbySegments.isEmpty()) {
            return;
        }

        int[] argb = HighlightRenderTypes.decomposeColor(this.pathColorArgb);
        DustParticleOptions dust = new DustParticleOptions(
                new Vector3f(argb[1] / 255.0F, argb[2] / 255.0F, argb[3] / 255.0F),
                0.9F
        );

        int segCount = nearbySegments.size();
        int particleCount = Math.min(MAX_PARTICLES_PER_BURST, segCount);
        double phase = ((this.tickCounter / 10) % 5) / 5.0;

        for (int k = 0; k < particleCount; k++) {
            double progress = ((k + phase) * segCount) / particleCount;
            int listIdx = ((int) Math.floor(progress)) % segCount;
            double frac = progress - Math.floor(progress);
            int segIndex = nearbySegments.get(listIdx);
            BlockPos start = this.path.get(segIndex);
            BlockPos end = this.path.get(segIndex + 1);
            double px = start.getX() + 0.5 + (end.getX() - start.getX()) * frac;
            double py = start.getY() + 0.5 + (end.getY() - start.getY()) * frac;
            double pz = start.getZ() + 0.5 + (end.getZ() - start.getZ()) * frac;
            minecraft.level.addParticle(dust, px, py, pz, 0.0, 0.01, 0.0);
        }
    }

    private static String clearKeyHint = "X";

    public static void setClearKeyHint(String hint) {
        if (hint != null && !hint.isBlank()) {
            clearKeyHint = hint;
        }
    }

    /**
     * 在屏幕顶部居中渲染当前活跃指引线清除提示及远距离/跨维度目标的 HUD 方向指示胶囊（黑白像素风）。
     */
    public void onRenderGui(RenderGuiEvent.Post event) {
        if (!isActive()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.options.hideGui) {
            return;
        }
        long remainingMs = this.expireAtMillis - System.currentTimeMillis();
        if (remainingMs <= 0L) {
            return;
        }
        int remainingSec = (int) Math.max(1L, (remainingMs + 999L) / 1000L);

        ResourceLocation playerDim = minecraft.level.dimension().location();
        Vec3 eyePos = minecraft.player.getEyePosition();
        Vec3 lookVec = minecraft.player.getLookAngle().normalize();
        double renderDistThreshold = (minecraft.options.getEffectiveRenderDistance() * 16.0) * 0.85;

        GuiGraphics gui = event.getGuiGraphics();
        Font font = minecraft.font;
        int screenWidth = gui.guiWidth();
        int y = 10;
        int pillHeight = 16;
        int gap = 3;

        // 始终在顶部显示极简黑白清除提示胶囊，确保玩家随时知道如何主动消除指引线
        Component dismissTip = Component.translatable(
                "ae2toolkit.hud.dismiss_hint",
                clearKeyHint,
                remainingSec
        );
        int tipW = font.width(dismissTip) + 14;
        int tipX = (screenWidth - tipW) / 2;
        gui.fill(tipX, y, tipX + tipW, y + 14, com.ae2toolkit.client.screen.DiagnosticTheme.HUD_BG);
        gui.fill(tipX, y, tipX + tipW, y + 1, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);
        gui.fill(tipX, y + 13, tipX + tipW, y + 14, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);
        gui.fill(tipX, y, tipX + 2, y + 14, com.ae2toolkit.client.screen.DiagnosticTheme.CORNER_ACCENT);
        gui.fill(tipX + tipW - 1, y, tipX + tipW, y + 14, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);
        gui.drawString(font, dismissTip, tipX + 7, y + 3, com.ae2toolkit.client.screen.DiagnosticTheme.TEXT_PRIMARY, false);
        y += 17;

        int shown = 0;

        for (HighlightTarget target : this.targets) {
            if (shown >= MAX_HUD_PILLS) {
                break;
            }
            boolean crossDim = !playerDim.equals(target.dimension());
            double dist = 0.0;
            Vec3 toTarget = Vec3.ZERO;

            if (!crossDim) {
                Vec3 targetCenter = Vec3.atCenterOf(target.pos());
                toTarget = targetCenter.subtract(eyePos);
                dist = toTarget.length();
                boolean beyondRenderDist = dist > renderDistThreshold;
                boolean outsideLookCone = dist > 20.0
                        && (dist > 1.0E-4 && toTarget.scale(1.0 / dist).dot(lookVec) < HUD_CONE_COS);
                if (!beyondRenderDist && !outsideLookCone) {
                    continue;
                }
            }

            String arrow = crossDim
                    ? "✦"
                    : computeDirectionArrow(lookVec, minecraft.player.getYRot(), toTarget);
            String displayLabel = target.label().isEmpty()
                    ? Component.translatable("ae2toolkit.hud.indicator.default_label").getString()
                    : target.label();
            BlockPos pos = target.pos();

            Component text = crossDim
                    ? Component.translatable(
                            "ae2toolkit.hud.indicator.cross_dim",
                            arrow,
                            displayLabel,
                            target.dimension().toString(),
                            pos.getX(),
                            pos.getY(),
                            pos.getZ(),
                            remainingSec
                    )
                    : Component.translatable(
                            "ae2toolkit.hud.indicator.same_dim",
                            arrow,
                            displayLabel,
                            Math.round(dist),
                            pos.getX(),
                            pos.getY(),
                            pos.getZ(),
                            remainingSec
                    );

            int textWidth = font.width(text);
            int padX = 7;
            int accentWidth = 2;
            int pillWidth = textWidth + padX * 2 + accentWidth + 2;
            int x = (screenWidth - pillWidth) / 2;

            gui.fill(x, y, x + pillWidth, y + pillHeight, com.ae2toolkit.client.screen.DiagnosticTheme.HUD_BG);
            gui.fill(x, y, x + accentWidth, y + pillHeight, com.ae2toolkit.client.screen.DiagnosticTheme.CORNER_ACCENT);
            gui.fill(x + accentWidth, y, x + pillWidth, y + 1, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);
            gui.fill(x + accentWidth, y + pillHeight - 1, x + pillWidth, y + pillHeight, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);
            gui.fill(x + pillWidth - 1, y, x + pillWidth, y + pillHeight, com.ae2toolkit.client.screen.DiagnosticTheme.BORDER_OUTER);

            int textY = y + (pillHeight - font.lineHeight) / 2 + 1;
            gui.drawString(font, text, x + accentWidth + padX, textY, com.ae2toolkit.client.screen.DiagnosticTheme.TEXT_PRIMARY, false);

            y += pillHeight + gap;
            shown++;
        }
    }

    /**
     * 客户端断开连接时立即清理状态，避免残留跨服高亮。
     */
    public void onDisconnect() {
        clear();
    }

    private void renderTargetFaces(
            HighlightTarget target,
            Matrix4f posMat,
            VertexConsumer faceConsumer,
            double pulse
    ) {
        int[] argb = HighlightRenderTypes.decomposeColor(target.colorArgb());
        int baseA = argb[0] == 0 ? 255 : argb[0];
        int r = argb[1];
        int g = argb[2];
        int b = argb[3];

        BlockPos pos = target.pos();
        float minX = pos.getX() - BOX_EXPAND;
        float minY = pos.getY() - BOX_EXPAND;
        float minZ = pos.getZ() - BOX_EXPAND;
        float maxX = pos.getX() + 1.0F + BOX_EXPAND;
        float maxY = pos.getY() + 1.0F + BOX_EXPAND;
        float maxZ = pos.getZ() + 1.0F + BOX_EXPAND;

        int normalFaceAlpha = clampAlpha(baseA * 0.22 * (0.75 + 0.25 * pulse));
        int sideFaceAlpha = clampAlpha(baseA * 0.46 * (0.80 + 0.20 * pulse));
        int sideR = Math.min(255, r + (255 - r) * 35 / 100);
        int sideG = Math.min(255, g + (255 - g) * 35 / 100);
        int sideB = Math.min(255, b + (255 - b) * 35 / 100);

        Direction highlightSide = target.side();
        for (Direction face : Direction.values()) {
            boolean isTargetSide = face == highlightSide;
            int fr = isTargetSide ? sideR : r;
            int fg = isTargetSide ? sideG : g;
            int fb = isTargetSide ? sideB : b;
            int fa = isTargetSide ? sideFaceAlpha : normalFaceAlpha;
            drawBoxFace(faceConsumer, posMat, face, minX, minY, minZ, maxX, maxY, maxZ, fr, fg, fb, fa);
        }
    }

    private void renderAllLines(
            Minecraft minecraft,
            ResourceLocation currentDim,
            PoseStack.Pose pose,
            VertexConsumer lineConsumer,
            double pulse,
            boolean occluded
    ) {
        for (HighlightTarget target : this.targets) {
            if (!currentDim.equals(target.dimension())) {
                continue;
            }
            int[] argb = HighlightRenderTypes.decomposeColor(target.colorArgb());
            int baseA = argb[0] == 0 ? 255 : argb[0];
            int alpha = clampAlpha(baseA * pulse * (occluded ? 0.42 : 1.0));
            BlockPos pos = target.pos();
            drawBoxWireframe(
                    lineConsumer,
                    pose,
                    pos.getX() - BOX_EXPAND,
                    pos.getY() - BOX_EXPAND,
                    pos.getZ() - BOX_EXPAND,
                    pos.getX() + 1.0F + BOX_EXPAND,
                    pos.getY() + 1.0F + BOX_EXPAND,
                    pos.getZ() + 1.0F + BOX_EXPAND,
                    argb[1],
                    argb[2],
                    argb[3],
                    alpha
            );
        }

        if (this.path.size() >= 2 && currentDim.equals(this.pathDimension)) {
            renderPathPolyline(pose, lineConsumer, occluded);
        }

        for (LinkGroup link : this.links) {
            if (!currentDim.equals(link.dimension()) || link.to().isEmpty()) {
                continue;
            }
            renderLinkGroup(minecraft, link, pose, lineConsumer, occluded);
        }
    }

    private void renderPathPolyline(PoseStack.Pose pose, VertexConsumer lineConsumer, boolean occluded) {
        int[] argb = HighlightRenderTypes.decomposeColor(this.pathColorArgb);
        int baseA = argb[0] == 0 ? 255 : argb[0];
        int alpha = clampAlpha(baseA * (occluded ? 0.36 : 0.92));

        for (int i = 0; i < this.path.size() - 1; i++) {
            BlockPos a = this.path.get(i);
            BlockPos bPos = this.path.get(i + 1);
            addLine(
                    lineConsumer,
                    pose,
                    a.getX() + 0.5F,
                    a.getY() + 0.5F,
                    a.getZ() + 0.5F,
                    bPos.getX() + 0.5F,
                    bPos.getY() + 0.5F,
                    bPos.getZ() + 0.5F,
                    argb[1],
                    argb[2],
                    argb[3],
                    alpha
            );
        }
    }

    private void renderLinkGroup(
            Minecraft minecraft,
            LinkGroup link,
            PoseStack.Pose pose,
            VertexConsumer lineConsumer,
            boolean occluded
    ) {
        int[] argb = HighlightRenderTypes.decomposeColor(link.colorArgb());
        int baseA = argb[0] == 0 ? 255 : argb[0];
        int alpha = clampAlpha(baseA * (occluded ? 0.38 : 0.90));

        double p0x = link.from().getX() + 0.5;
        double p0y = link.from().getY() + 0.5;
        double p0z = link.from().getZ() + 0.5;

        for (BlockPos toPos : link.to()) {
            double p2x = toPos.getX() + 0.5;
            double p2y = toPos.getY() + 0.5;
            double p2z = toPos.getZ() + 0.5;

            double dx = p2x - p0x;
            double dy = p2y - p0y;
            double dz = p2z - p0z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double lift = Math.max(0.5, Math.min(6.0, dist * 0.15));

            double p1x = (p0x + p2x) * 0.5;
            double p1y = (p0y + p2y) * 0.5 + lift;
            double p1z = (p0z + p2z) * 0.5;

            boolean dashed = link.dashedForUnloaded() && minecraft.level != null && !minecraft.level.isLoaded(toPos);

            for (int seg = 0; seg < BEZIER_SEGMENTS; seg++) {
                if (dashed && (seg % 2 == 1)) {
                    continue;
                }
                double t0 = (double) seg / BEZIER_SEGMENTS;
                double t1 = (double) (seg + 1) / BEZIER_SEGMENTS;

                float x1 = (float) quadBezier(p0x, p1x, p2x, t0);
                float y1 = (float) quadBezier(p0y, p1y, p2y, t0);
                float z1 = (float) quadBezier(p0z, p1z, p2z, t0);
                float x2 = (float) quadBezier(p0x, p1x, p2x, t1);
                float y2 = (float) quadBezier(p0y, p1y, p2y, t1);
                float z2 = (float) quadBezier(p0z, p1z, p2z, t1);

                addLine(lineConsumer, pose, x1, y1, z1, x2, y2, z2, argb[1], argb[2], argb[3], alpha);
            }
        }
    }

    private void notifyIfFarOrCrossDimension(List<HighlightTarget> incomingTargets) {
        if (incomingTargets.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        ResourceLocation playerDim = minecraft.level.dimension().location();
        Vec3 playerPos = minecraft.player.position();
        double renderDistBlocks = minecraft.options.getEffectiveRenderDistance() * 16.0;

        for (HighlightTarget target : incomingTargets) {
            BlockPos pos = target.pos();
            String copyCoords = pos.getX() + " " + pos.getY() + " " + pos.getZ();
            boolean crossDim = !playerDim.equals(target.dimension());
            double dist = crossDim ? 0.0 : playerPos.distanceTo(Vec3.atCenterOf(pos));
            if (!crossDim && dist <= renderDistBlocks) {
                continue;
            }

            Component copyBtn = Component.translatable("ae2toolkit.highlight.copy_coords")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.AQUA)
                            .withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyCoords))
                            .withHoverEvent(new HoverEvent(
                                    HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("ae2toolkit.highlight.copy_coords_hover", copyCoords)
                            )));

            MutableComponent msg = crossDim
                    ? Component.translatable(
                            "ae2toolkit.highlight.far_cross_dim",
                            target.dimension().toString(),
                            pos.getX(),
                            pos.getY(),
                            pos.getZ()
                    ).withStyle(ChatFormatting.YELLOW)
                    : Component.translatable(
                            "ae2toolkit.highlight.far_out_of_range",
                            Math.round(dist),
                            pos.getX(),
                            pos.getY(),
                            pos.getZ()
                    ).withStyle(ChatFormatting.YELLOW);

            notifyClient(msg.append(Component.literal(" ")).append(copyBtn));
            break;
        }
    }

    private boolean hasRenderableInDimension(ResourceLocation dim) {
        for (HighlightTarget t : this.targets) {
            if (dim.equals(t.dimension())) {
                return true;
            }
        }
        if (this.path.size() >= 2 && dim.equals(this.pathDimension)) {
            return true;
        }
        for (LinkGroup l : this.links) {
            if (dim.equals(l.dimension()) && !l.to().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean isIdenticalSingleTarget(List<HighlightTarget> incoming) {
        return this.isActive()
                && this.targets.size() == 1
                && incoming.size() == 1
                && sameTargetLocation(this.targets.get(0), incoming.get(0));
    }

    private static boolean sameTargetLocation(HighlightTarget a, HighlightTarget b) {
        return a.dimension().equals(b.dimension())
                && a.pos().equals(b.pos())
                && a.side() == b.side();
    }

    private void ensureActiveTtl() {
        long now = System.currentTimeMillis();
        if (this.expireAtMillis <= now) {
            this.expireAtMillis = now + DEFAULT_DURATION_SECONDS * 1000L;
        }
    }

    private static long computeExpireAt(int durationSeconds) {
        int clamped = Math.max(MIN_DURATION_SECONDS, Math.min(MAX_DURATION_SECONDS, durationSeconds));
        return System.currentTimeMillis() + clamped * 1000L;
    }

    private static void notifyClient(Component message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(message, false);
        }
    }

    private static String computeDirectionArrow(Vec3 lookVec, float playerYRot, Vec3 toTarget) {
        double tx = toTarget.x;
        double tz = toTarget.z;
        if (tx * tx + tz * tz < 1.0E-4) {
            return toTarget.y >= 0.0 ? "↑" : "↓";
        }
        double fx = lookVec.x;
        double fz = lookVec.z;
        double fLenSq = fx * fx + fz * fz;
        if (fLenSq < 1.0E-6) {
            double yawRad = Math.toRadians(playerYRot);
            fx = -Math.sin(yawRad);
            fz = Math.cos(yawRad);
        } else {
            double invLen = 1.0 / Math.sqrt(fLenSq);
            fx *= invLen;
            fz *= invLen;
        }
        // 在 Minecraft 的 XZ 坐标系中，给定水平前向 (fx, fz)，水平右向恒为 (-fz, fx)
        double forwardDot = fx * tx + fz * tz;
        double rightDot = (-fz) * tx + fx * tz;
        double angleDeg = Math.toDegrees(Math.atan2(rightDot, forwardDot));
        int sector = ((int) Math.floor((angleDeg + 360.0 + 22.5) / 45.0)) & 7;
        return DIRECTION_ARROWS[sector];
    }

    private static double quadBezier(double p0, double p1, double p2, double t) {
        double u = 1.0 - t;
        return u * u * p0 + 2.0 * u * t * p1 + t * t * p2;
    }

    private static int clampAlpha(double value) {
        return Math.max(0, Math.min(255, (int) Math.round(value)));
    }

    private static void drawBoxWireframe(
            VertexConsumer consumer,
            PoseStack.Pose pose,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ,
            int r, int g, int b, int a
    ) {
        // 底面 4 条边
        addLine(consumer, pose, minX, minY, minZ, maxX, minY, minZ, r, g, b, a);
        addLine(consumer, pose, maxX, minY, minZ, maxX, minY, maxZ, r, g, b, a);
        addLine(consumer, pose, maxX, minY, maxZ, minX, minY, maxZ, r, g, b, a);
        addLine(consumer, pose, minX, minY, maxZ, minX, minY, minZ, r, g, b, a);
        // 顶面 4 条边
        addLine(consumer, pose, minX, maxY, minZ, maxX, maxY, minZ, r, g, b, a);
        addLine(consumer, pose, maxX, maxY, minZ, maxX, maxY, maxZ, r, g, b, a);
        addLine(consumer, pose, maxX, maxY, maxZ, minX, maxY, maxZ, r, g, b, a);
        addLine(consumer, pose, minX, maxY, maxZ, minX, maxY, minZ, r, g, b, a);
        // 竖直 4 条边
        addLine(consumer, pose, minX, minY, minZ, minX, maxY, minZ, r, g, b, a);
        addLine(consumer, pose, maxX, minY, minZ, maxX, maxY, minZ, r, g, b, a);
        addLine(consumer, pose, maxX, minY, maxZ, maxX, maxY, maxZ, r, g, b, a);
        addLine(consumer, pose, minX, minY, maxZ, minX, maxY, maxZ, r, g, b, a);
    }

    private static void drawBoxFace(
            VertexConsumer consumer,
            Matrix4f posMat,
            Direction face,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ,
            int r, int g, int b, int a
    ) {
        switch (face) {
            case DOWN -> addQuad(consumer, posMat,
                    minX, minY, minZ, maxX, minY, minZ, maxX, minY, maxZ, minX, minY, maxZ, r, g, b, a);
            case UP -> addQuad(consumer, posMat,
                    minX, maxY, maxZ, maxX, maxY, maxZ, maxX, maxY, minZ, minX, maxY, minZ, r, g, b, a);
            case NORTH -> addQuad(consumer, posMat,
                    maxX, minY, minZ, minX, minY, minZ, minX, maxY, minZ, maxX, maxY, minZ, r, g, b, a);
            case SOUTH -> addQuad(consumer, posMat,
                    minX, minY, maxZ, maxX, minY, maxZ, maxX, maxY, maxZ, minX, maxY, maxZ, r, g, b, a);
            case WEST -> addQuad(consumer, posMat,
                    minX, minY, minZ, minX, minY, maxZ, minX, maxY, maxZ, minX, maxY, minZ, r, g, b, a);
            case EAST -> addQuad(consumer, posMat,
                    maxX, minY, maxZ, maxX, minY, minZ, maxX, maxY, minZ, maxX, maxY, maxZ, r, g, b, a);
        }
    }

    private static void addQuad(
            VertexConsumer consumer,
            Matrix4f posMat,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float x4, float y4, float z4,
            int r, int g, int b, int a
    ) {
        consumer.addVertex(posMat, x1, y1, z1).setColor(r, g, b, a);
        consumer.addVertex(posMat, x2, y2, z2).setColor(r, g, b, a);
        consumer.addVertex(posMat, x3, y3, z3).setColor(r, g, b, a);
        consumer.addVertex(posMat, x4, y4, z4).setColor(r, g, b, a);
    }

    private static void addLine(
            VertexConsumer consumer,
            PoseStack.Pose pose,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            int r, int g, int b, int a
    ) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-5F) {
            return;
        }
        float nx = dx / len;
        float ny = dy / len;
        float nz = dz / len;
        consumer.addVertex(pose, x1, y1, z1).setColor(r, g, b, a).setNormal(pose, nx, ny, nz);
        consumer.addVertex(pose, x2, y2, z2).setColor(r, g, b, a).setNormal(pose, nx, ny, nz);
    }
}
