package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.render.WorldHighlighter;
import com.ae2toolkit.network.DismantleActionPayload;
import com.ae2toolkit.network.OpenDismantleScreenPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 「多方块一键拆除确认」黑白像素界面：
 * - 展示识别到的多方块名称、所属模组、尺寸、方块总数与完整待回收清单；
 * - 提供「回收到：AE 网络 / 玩家背包」一键切换按钮（实时记忆偏好并提示 AE 在线状态）；
 * - 打开时同步高亮待拆除范围，点击确认后由服务端安全拆解并回收全部方块及容器物品。
 */
public class DismantleConfirmScreen extends Screen {
    private static final int ROW_H = 18;

    private final OpenDismantleScreenPayload data;
    private final List<Map.Entry<ResourceLocation, Integer>> itemEntries;
    private boolean recycleToAe;
    private double scroll = 0.0;

    private int panelX, panelY, panelW, panelH;
    private int listX, listY, listW, listH;

    private @Nullable DiagnosticTheme.FlatButton toggleDestBtn;
    private @Nullable DiagnosticTheme.FlatButton confirmBtn;

    public DismantleConfirmScreen(OpenDismantleScreenPayload data) {
        super(Component.translatable("ae2toolkit.dismantle.ui.title"));
        this.data = data;
        this.itemEntries = new ArrayList<>(data.itemCounts().entrySet());
        this.recycleToAe = data.recycleToAe();
    }

    @Override
    protected void init() {
        super.init();
        this.panelW = Math.max(260, Math.min(this.width - 24, 380));
        this.panelH = Math.max(190, Math.min(this.height - 24, 290));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        this.listX = this.panelX + 8;
        this.listY = this.panelY + 62;
        this.listW = this.panelW - 16;
        this.listH = Math.max(48, this.panelH - 114);

        // 右上关闭按钮
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                this.panelX + this.panelW - 24, this.panelY + 5, 18, 18,
                Component.literal("×"),
                btn -> onClose()
        ));

        // 回收目标切换按钮（AE 网络 ⇄ 玩家背包）
        int toggleY = this.panelY + this.panelH - 46;
        this.toggleDestBtn = DiagnosticTheme.FlatButton.create(
                this.panelX + 8, toggleY, this.panelW - 16, 18,
                getDestButtonLabel(),
                btn -> {
                    this.recycleToAe = !this.recycleToAe;
                    btn.setMessage(getDestButtonLabel());
                    if (this.toggleDestBtn != null) {
                        this.toggleDestBtn.setHighlighted(this.recycleToAe);
                    }
                    PacketDistributor.sendToServer(new DismantleActionPayload(
                            DismantleActionPayload.Action.SET_RECYCLE_TO_AE,
                            ResourceLocation.fromNamespaceAndPath("ae2toolkit", "dismantle"),
                            this.data.anchorPos(),
                            Rotation.NONE,
                            this.recycleToAe,
                            Map.of(),
                            Map.of(),
                            List.of()
                    ));
                    DiagnosticTheme.playClickSound();
                }
        ).setHighlighted(this.recycleToAe);
        addRenderableWidget(this.toggleDestBtn);

        // 底部确认拆除 + 取消按钮
        int btnY = this.panelY + this.panelH - 24;
        int halfW = (this.panelW - 20) / 2;
        this.confirmBtn = DiagnosticTheme.FlatButton.create(
                this.panelX + 8, btnY, halfW, 18,
                Component.translatable("ae2toolkit.dismantle.ui.confirm_btn", this.data.positions().size()),
                btn -> executeConfirmDismantle()
        ).setHighlighted(true);
        addRenderableWidget(this.confirmBtn);

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                this.panelX + 12 + halfW, btnY, this.panelW - 20 - halfW, 18,
                Component.translatable("ae2toolkit.dismantle.ui.cancel_btn"),
                btn -> onClose()
        ));

        // 预览高亮即将拆除的范围（最多高亮前 400 个代表方块防止卡顿）
        highlightDismantlePreview();
    }

    private void highlightDismantlePreview() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || this.data.positions().isEmpty()) {
            return;
        }
        ResourceLocation dim = mc.level.dimension().location();
        List<BlockPos> all = this.data.positions();
        int step = Math.max(1, all.size() / 400);
        List<WorldHighlighter.HighlightTarget> targets = new ArrayList<>();
        for (int i = 0; i < all.size(); i += step) {
            targets.add(new WorldHighlighter.HighlightTarget(dim, all.get(i), null, 0xFFFFFFFF, ""));
        }
        WorldHighlighter.getInstance().highlightBlocks(targets, 15, false);
    }

    private Component getDestButtonLabel() {
        if (this.recycleToAe) {
            String status = this.data.aeOnline() ? "AE在线" : (this.data.aeLinked() ? "AE离线→回退背包" : "AE未链接→回退背包");
            return Component.translatable("ae2toolkit.dismantle.ui.dest_ae", status);
        }
        return Component.translatable("ae2toolkit.dismantle.ui.dest_inv");
    }

    private void executeConfirmDismantle() {
        PacketDistributor.sendToServer(new DismantleActionPayload(
                DismantleActionPayload.Action.EXECUTE_DISMANTLE,
                ResourceLocation.fromNamespaceAndPath("ae2toolkit", "dismantle"),
                this.data.anchorPos(),
                Rotation.NONE,
                this.recycleToAe,
                Map.of(),
                Map.of(),
                this.data.positions()
        ));
        WorldHighlighter.getInstance().clear();
        DiagnosticTheme.playClickSound();
        onClose();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(g);
        DiagnosticTheme.drawPixelWindow(g, this.panelX, this.panelY, this.panelW, this.panelH);
        g.fill(this.panelX + 2, this.panelY + 2, this.panelX + this.panelW - 2, this.panelY + 25, DiagnosticTheme.BG_HEADER);
        g.fill(this.panelX + 2, this.panelY + 25, this.panelX + this.panelW - 2, this.panelY + 26, DiagnosticTheme.BORDER_INNER);

        String title = Component.translatable("ae2toolkit.dismantle.ui.title").getString();
        g.drawString(this.font, title, this.panelX + 8, this.panelY + 9, DiagnosticTheme.TEXT_PRIMARY, false);

        // 结构信息摘要区
        DiagnosticTheme.drawPanel(g, this.panelX + 8, this.panelY + 30, this.panelW - 16, 28,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        String nameLine = this.data.structureName() + "  [" + this.data.modName() + "]";
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, nameLine, this.panelW - 26),
                this.panelX + 13, this.panelY + 34, DiagnosticTheme.TEXT_EMPHASIS, false);
        String infoLine = Component.translatable(
                "ae2toolkit.dismantle.ui.summary",
                this.data.dimensionsText(),
                this.data.positions().size(),
                this.data.anchorPos().toShortString()
        ).getString();
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, infoLine, this.panelW - 26),
                this.panelX + 13, this.panelY + 46, DiagnosticTheme.TEXT_SECONDARY, false);

        // 待回收方块清单
        DiagnosticTheme.drawPanel(g, this.listX, this.listY, this.listW, this.listH,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        double maxScroll = Math.max(0.0, this.itemEntries.size() * ROW_H - (this.listH - 2));
        this.scroll = Math.max(0.0, Math.min(maxScroll, this.scroll));

        g.enableScissor(this.listX + 1, this.listY + 1, this.listX + this.listW - 1, this.listY + this.listH - 1);
        try {
            int first = Math.max(0, (int) Math.floor(this.scroll / ROW_H));
            int last = Math.min(this.itemEntries.size() - 1, (int) Math.ceil((this.scroll + this.listH) / ROW_H));
            for (int i = first; i <= last; i++) {
                Map.Entry<ResourceLocation, Integer> e = this.itemEntries.get(i);
                int ry = this.listY + 1 + i * ROW_H - (int) Math.round(this.scroll);
                if (ry + ROW_H <= this.listY || ry >= this.listY + this.listH) continue;

                int bg = (i % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
                g.fill(this.listX + 1, ry, this.listX + this.listW - 1, ry + ROW_H, bg);

                Item item = BuiltInRegistries.ITEM.get(e.getKey());
                if (item != null && item != Items.AIR) {
                    g.renderItem(new ItemStack(item), this.listX + 4, ry + 1);
                    String name = item.getDescription().getString();
                    String cnt = "×" + e.getValue();
                    int cntW = this.font.width(cnt);
                    DiagnosticTheme.drawRightAligned(g, this.font, cnt, this.listX + this.listW - 6, ry + 5, DiagnosticTheme.TEXT_EMPHASIS);
                    g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, name, this.listW - 36 - cntW),
                            this.listX + 24, ry + 5, DiagnosticTheme.TEXT_PRIMARY, false);
                }
            }
        } finally {
            g.disableScissor();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= this.listX && mouseX <= this.listX + this.listW
                && mouseY >= this.listY && mouseY <= this.listY + this.listH) {
            double max = Math.max(0.0, this.itemEntries.size() * ROW_H - (this.listH - 2));
            this.scroll = Math.max(0.0, Math.min(max, this.scroll - scrollY * ROW_H * 2.0));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (DiagnosticTheme.isInventoryCloseKey(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        super.removed();
        WorldHighlighter.getInstance().clear();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
