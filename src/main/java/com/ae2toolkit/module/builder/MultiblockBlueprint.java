package com.ae2toolkit.module.builder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

/**
 * 统一的多方块结构蓝图模型（用于 UI 3D 预览、构筑前/构筑后/通电状态切换、世界全息投影与从 AE2 网络一键取货建造）。
 * 所有坐标均规范化至 [0..sizeX-1, 0..sizeY-1, 0..sizeZ-1]。
 */
public final class MultiblockBlueprint {

    public enum PreviewMode {
        BEFORE_BUILD,
        AFTER_BUILD,
        POWERED
    }

    public record BlockEntry(BlockPos relPos, BlockState state) {
    }

    private final ResourceLocation id;
    private final String modId;
    private final String modName;
    private final String displayName;
    private final ItemStack icon;
    private final String specialKind;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final List<BlockEntry> blocks;
    private final Map<Item, Integer> materialCounts;
    private final List<BlueprintConfig.ParamDef> configSchema;
    private final Map<String, Integer> configValues;
    private volatile List<BlockEntry> cachedSurfaceBlocks;

    public MultiblockBlueprint(
            ResourceLocation id,
            String modId,
            String modName,
            String displayName,
            ItemStack icon,
            List<BlockEntry> rawBlocks
    ) {
        this(id, modId, modName, displayName, icon, "", rawBlocks, List.of(), Map.of());
    }

    public MultiblockBlueprint(
            ResourceLocation id,
            String modId,
            String modName,
            String displayName,
            ItemStack icon,
            String specialKind,
            List<BlockEntry> rawBlocks
    ) {
        this(id, modId, modName, displayName, icon, specialKind, rawBlocks, List.of(), Map.of());
    }

    public MultiblockBlueprint(
            ResourceLocation id,
            String modId,
            String modName,
            String displayName,
            ItemStack icon,
            String specialKind,
            List<BlockEntry> rawBlocks,
            List<BlueprintConfig.ParamDef> configSchema,
            Map<String, Integer> configValues
    ) {
        this.id = id;
        this.modId = modId;
        this.modName = modName;
        this.displayName = displayName;
        this.specialKind = specialKind == null ? "" : specialKind;
        this.configSchema = configSchema == null ? List.of() : List.copyOf(configSchema);
        this.configValues = configValues == null ? Map.of() : Map.copyOf(configValues);

        // 过滤空气并规范化坐标至原点 (0, 0, 0)
        Map<BlockPos, BlockState> deduped = new LinkedHashMap<>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        for (BlockEntry e : rawBlocks) {
            if (e == null || e.state() == null || e.state().isAir() || e.state().is(Blocks.VOID_AIR) || e.state().is(Blocks.CAVE_AIR)) {
                continue;
            }
            BlockPos p = e.relPos();
            if (p.getX() < minX) minX = p.getX();
            if (p.getY() < minY) minY = p.getY();
            if (p.getZ() < minZ) minZ = p.getZ();
            if (p.getX() > maxX) maxX = p.getX();
            if (p.getY() > maxY) maxY = p.getY();
            if (p.getZ() > maxZ) maxZ = p.getZ();
            deduped.put(p.immutable(), e.state());
        }

        if (deduped.isEmpty()) {
            this.sizeX = 0;
            this.sizeY = 0;
            this.sizeZ = 0;
            this.blocks = List.of();
            this.materialCounts = Map.of();
            this.icon = icon;
            return;
        }

        this.sizeX = maxX - minX + 1;
        this.sizeY = maxY - minY + 1;
        this.sizeZ = maxZ - minZ + 1;

        List<BlockEntry> normalized = new ArrayList<>(deduped.size());
        Map<Item, Integer> counts = new LinkedHashMap<>();
        Item fallbackIconItem = Items.AIR;

        for (Map.Entry<BlockPos, BlockState> entry : deduped.entrySet()) {
            BlockPos p = entry.getKey();
            BlockPos normPos = new BlockPos(p.getX() - minX, p.getY() - minY, p.getZ() - minZ);
            BlockState st = entry.getValue();
            normalized.add(new BlockEntry(normPos, st));

            Item item = st.getBlock().asItem();
            if (item != Items.AIR) {
                counts.merge(item, 1, Integer::sum);
                if (fallbackIconItem == Items.AIR) {
                    fallbackIconItem = item;
                }
            }
        }

        normalized.sort(Comparator.comparingInt((BlockEntry e) -> e.relPos().getY())
                .thenComparingInt(e -> e.relPos().getZ())
                .thenComparingInt(e -> e.relPos().getX()));

        List<Map.Entry<Item, Integer>> sortedMat = new ArrayList<>(counts.entrySet());
        sortedMat.sort(Comparator.comparingInt((Map.Entry<Item, Integer> e) -> e.getValue()).reversed());
        Map<Item, Integer> orderedCounts = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> e : sortedMat) {
            orderedCounts.put(e.getKey(), e.getValue());
        }

        this.blocks = List.copyOf(normalized);
        this.materialCounts = Map.copyOf(orderedCounts);
        if (icon != null && !icon.isEmpty()) {
            this.icon = icon;
        } else if (fallbackIconItem != Items.AIR) {
            this.icon = new ItemStack(fallbackIconItem);
        } else {
            this.icon = ItemStack.EMPTY;
        }
    }

    public ResourceLocation id() {
        return this.id;
    }

    public String modId() {
        return this.modId;
    }

    public String modName() {
        return this.modName;
    }

    public String displayName() {
        return this.displayName;
    }

    public ItemStack icon() {
        return this.icon != null ? this.icon : ItemStack.EMPTY;
    }

    public String specialKind() {
        return this.specialKind;
    }

    public List<BlueprintConfig.ParamDef> configSchema() {
        return this.configSchema;
    }

    public Map<String, Integer> configValues() {
        return this.configValues;
    }

    public boolean isConfigurable() {
        return !this.configSchema.isEmpty();
    }

    public String configSummary() {
        return BlueprintConfig.summarize(this.configSchema, this.configValues);
    }

    public int sizeX() {
        return this.sizeX;
    }

    public int sizeY() {
        return this.sizeY;
    }

    public int sizeZ() {
        return this.sizeZ;
    }

    public List<BlockEntry> blocks() {
        return this.blocks;
    }

    /**
     * 仅保留外露/表面可见方块（剔除六面均被实心方块包裹的内部方块），
     * 让星渊仪等数千方块的大型多方块在 3D 预览中完整渲染且流畅不截断。
     */
    public List<BlockEntry> surfaceBlocks() {
        List<BlockEntry> cached = this.cachedSurfaceBlocks;
        if (cached != null) {
            return cached;
        }
        if (this.blocks.size() <= 800) {
            this.cachedSurfaceBlocks = this.blocks;
            return this.blocks;
        }
        Set<BlockPos> opaqueSet = new HashSet<>(this.blocks.size() * 2);
        for (BlockEntry e : this.blocks) {
            if (e.state().canOcclude() && e.state().getRenderShape() == RenderShape.MODEL) {
                opaqueSet.add(e.relPos());
            }
        }
        List<BlockEntry> surface = new ArrayList<>(this.blocks.size());
        for (BlockEntry e : this.blocks) {
            if (!e.state().canOcclude() || e.state().getRenderShape() != RenderShape.MODEL) {
                surface.add(e);
                continue;
            }
            BlockPos p = e.relPos();
            boolean hidden = true;
            for (Direction d : Direction.values()) {
                if (!opaqueSet.contains(p.relative(d))) {
                    hidden = false;
                    break;
                }
            }
            if (!hidden) {
                surface.add(e);
            }
        }
        this.cachedSurfaceBlocks = List.copyOf(surface);
        return this.cachedSurfaceBlocks;
    }

    public Map<Item, Integer> materialCounts() {
        return this.materialCounts;
    }

    public int totalBlocks() {
        return this.blocks.size();
    }

    public String dimensionsText() {
        return this.sizeX + "×" + this.sizeY + "×" + this.sizeZ;
    }

    /**
     * 按经过白名单严格校验的方块替换表生成衍生蓝图（保留原方块朝向属性与全部元数据）。
     */
    public MultiblockBlueprint withBlockOverrides(Map<ResourceLocation, ResourceLocation> rawOverrides) {
        return withOverrides(rawOverrides, Map.of());
    }

    /**
     * 按经过白名单严格校验的「按类型替换 + 按单格坐标替换」生成衍生蓝图（保留原方块朝向属性与全部元数据）。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public MultiblockBlueprint withOverrides(
            @Nullable Map<ResourceLocation, ResourceLocation> rawBlockOverrides,
            @Nullable Map<BlockPos, ResourceLocation> rawPosOverrides
    ) {
        Map<ResourceLocation, ResourceLocation> safeBlocks = MultiblockBlockPalette.sanitizeOverrides(this, rawBlockOverrides);
        boolean hasPos = rawPosOverrides != null && !rawPosOverrides.isEmpty();
        if (safeBlocks.isEmpty() && !hasPos) {
            return this;
        }
        List<BlockEntry> replaced = new ArrayList<>(this.blocks.size());
        boolean changedAny = false;
        for (BlockEntry entry : this.blocks) {
            ResourceLocation curId = BuiltInRegistries.BLOCK.getKey(entry.state().getBlock());
            ResourceLocation targetId = null;
            if (hasPos) {
                ResourceLocation cand = rawPosOverrides.get(entry.relPos());
                if (cand != null && MultiblockBlockPalette.isAllowedReplacement(this, curId, cand)) {
                    targetId = cand;
                }
            }
            if (targetId == null) {
                targetId = safeBlocks.get(curId);
            }
            if (targetId != null) {
                Block targetBlock = BuiltInRegistries.BLOCK.get(targetId);
                if (targetBlock != null && targetBlock != Blocks.AIR) {
                    BlockState newState = targetBlock.defaultBlockState();
                    for (Property prop : entry.state().getProperties()) {
                        if (newState.hasProperty(prop)) {
                            try {
                                newState = newState.setValue(prop, entry.state().getValue(prop));
                            } catch (Throwable ignored) {
                                // ignore incompatible value
                            }
                        }
                    }
                    replaced.add(new BlockEntry(entry.relPos(), newState));
                    changedAny = true;
                    continue;
                }
            }
            replaced.add(entry);
        }
        if (!changedAny) {
            return this;
        }
        return new MultiblockBlueprint(
                this.id, this.modId, this.modName, this.displayName,
                this.icon, this.specialKind, replaced, this.configSchema, this.configValues
        );
    }

    /**
     * 根据预览模式（构筑前 / 构筑后 / 通电运行）智能推导方块的视觉 BlockState。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState transformStateForPreview(BlockState original, PreviewMode mode) {
        if (mode == PreviewMode.BEFORE_BUILD || original == null || original.isAir()) {
            return original;
        }
        BlockState state = original;
        boolean wantFormed = (mode == PreviewMode.AFTER_BUILD || mode == PreviewMode.POWERED);
        boolean wantPowered = (mode == PreviewMode.POWERED);

        // 引力科技（AE2_GVT）成型外观转换：官方 HexagramHub.formedLooks 将框架/引力/反引力/悖论块切换为 *_joined 连接态！
        if (wantFormed) {
            ResourceLocation bid = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (bid != null && "ae2_gvt".equals(bid.getNamespace())) {
                String joinedPath = switch (bid.getPath()) {
                    case "gravity_block" -> "gravity_block_joined";
                    case "antigravity_block" -> "antigravity_block_joined";
                    case "paradox_block" -> "paradox_block_joined";
                    case "machine_frame" -> "machine_frame_joined";
                    default -> null;
                };
                if (joinedPath != null) {
                    Block joined = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("ae2_gvt", joinedPath));
                    if (joined != null && joined != Blocks.AIR) {
                        state = joined.defaultBlockState();
                    }
                }
            }
        }

        for (Property<?> prop : state.getProperties()) {
            String name = prop.getName().toLowerCase();
            try {
                if (prop instanceof BooleanProperty bp) {
                    if (name.equals("invisible")) {
                        // NeoEcoAE 等模组外壳在预览中始终强制可见，防止整机变透明
                        state = state.setValue(bp, false);
                    } else if (wantFormed && (name.equals("formed") || name.equals("assembled")
                            || name.equals("machine_assembled") || name.contains("assembled")
                            || name.equals("used") || name.equals("addon_used")
                            || name.equals("complete") || name.equals("multiblock")
                            || name.equals("multiblocked") || name.equals("mounted")
                            || name.equals("connected"))) {
                        state = state.setValue(bp, true);
                    } else if (wantPowered && (name.equals("powered") || name.equals("active") || name.equals("lit")
                            || name.equals("working") || name.equals("online") || name.equals("running")
                            || name.equals("energized") || name.equals("crafting") || name.equals("enabled")
                            || name.equals("busy") || name.equals("on") || name.equals("state"))) {
                        state = state.setValue(bp, true);
                    } else if (!wantPowered && (name.equals("powered") || name.equals("active") || name.equals("lit")
                            || name.equals("working") || name.equals("running") || name.equals("on"))) {
                        state = state.setValue(bp, false);
                    }
                } else if (prop instanceof EnumProperty ep) {
                    if (wantPowered && (name.equals("state") || name.equals("controller_state") || name.equals("status"))) {
                        for (Object val : ep.getPossibleValues()) {
                            String v = val.toString().toLowerCase();
                            if (v.equals("online") || v.equals("active") || v.equals("powered") || v.equals("running")) {
                                state = state.setValue(ep, (Enum) val);
                                break;
                            }
                        }
                    } else if (wantFormed && (name.equals("state") || name.equals("status"))) {
                        for (Object val : ep.getPossibleValues()) {
                            String v = val.toString().toLowerCase();
                            if (v.equals("formed") || v.equals("assembled") || v.equals("idle")) {
                                state = state.setValue(ep, (Enum) val);
                                break;
                            }
                        }
                    } else if (name.equals("lamp")) {
                        // AE2MM 等状态指示灯：通电绿灯、成型黄灯
                        String targetLamp = wantPowered ? "green" : "yellow";
                        for (Object val : ep.getPossibleValues()) {
                            if (val.toString().toLowerCase().equals(targetLamp)) {
                                state = state.setValue(ep, (Enum) val);
                                break;
                            }
                        }
                    }
                } else if (prop instanceof IntegerProperty ip && wantPowered && (name.equals("phase") || name.equals("light_level"))) {
                    // 例如 AE2 Lunyi PrismCoreBlock.PHASE 或 AdvancedAE QuantumCoreBlock.LIGHT_LEVEL
                    int max = ip.getPossibleValues().stream().mapToInt(Integer::intValue).max().orElse(0);
                    if (max > 0) {
                        state = state.setValue(ip, max);
                    }
                }
            } catch (Throwable ignored) {
                // 保持原属性
            }
        }
        return com.ae2toolkit.api.Ae2ToolkitApi.applyPreviewOverridesAndTransformers(original, state, mode);
    }

    public static BlockPos rotateRelPos(BlockPos pos, int sizeX, int sizeZ, Rotation rotation) {
        if (rotation == null || rotation == Rotation.NONE) {
            return pos;
        }
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        int maxX = Math.max(0, sizeX - 1);
        int maxZ = Math.max(0, sizeZ - 1);
        return switch (rotation) {
            case CLOCKWISE_90 -> new BlockPos(maxZ - z, y, x);
            case CLOCKWISE_180 -> new BlockPos(maxX - x, y, maxZ - z);
            case COUNTERCLOCKWISE_90 -> new BlockPos(z, y, maxX - x);
            default -> pos;
        };
    }

    /**
     * 按水平旋转生成旋转后的方块列表（保证旋转后仍在非负包围盒内）。
     */
    public List<BlockEntry> rotatedBlocks(Rotation rotation) {
        return rotateEntries(this.blocks, rotation);
    }

    /**
     * 按水平旋转生成仅含外表面的方块列表（用于旋转后超大结构全息投影流畅渲染且不截断）。
     */
    public List<BlockEntry> rotatedSurfaceBlocks(Rotation rotation) {
        return rotateEntries(surfaceBlocks(), rotation);
    }

    private List<BlockEntry> rotateEntries(List<BlockEntry> source, Rotation rotation) {
        if (rotation == null || rotation == Rotation.NONE || source.isEmpty()) {
            return source;
        }
        List<BlockEntry> out = new ArrayList<>(source.size());
        for (BlockEntry entry : source) {
            BlockPos rotPos = rotateRelPos(entry.relPos(), this.sizeX, this.sizeZ, rotation);
            BlockState rotState = rotateBlockState(entry.state(), rotation);
            out.add(new BlockEntry(rotPos, rotState));
        }
        return out;
    }

    /**
     * 健壮旋转 BlockState：
     * 1. 优先调用方块原生 {@link BlockState#rotate(Rotation)}（保留原版楼梯/活板门/玻璃板/墙体等精确几何旋转）；
     * 2. 若方块未重写 {@code Block.rotate(BlockState, Rotation)}（例如所有继承 AE2 {@code AEBaseBlock} 的附属方块、
     *    NeoEcoAE、AE2 引力科技、万象构序、扩展AE Plus、CustomMachinery 等），自动按属性旋转
     *    Direction、Direction.Axis、四向布尔连接（north/east/south/west）、column_x/z 形状与 16 向 rotation。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState rotateBlockState(BlockState state, Rotation rotation) {
        if (state == null || state.isAir() || rotation == null || rotation == Rotation.NONE) {
            return state;
        }
        BlockState rotated = state;
        try {
            rotated = state.rotate(rotation);
        } catch (Throwable ignored) {
            // fall back to property-based rotation
        }
        if (rotated != state) {
            return rotated;
        }

        BlockState out = state;
        boolean swapXZ = (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90);
        BooleanProperty propN = null, propE = null, propS = null, propW = null;

        for (Property prop : state.getProperties()) {
            try {
                Class<?> valCls = prop.getValueClass();
                if (valCls == Direction.class) {
                    Direction cur = (Direction) state.getValue(prop);
                    Direction next = rotation.rotate(cur);
                    if (next != cur && prop.getPossibleValues().contains(next)) {
                        out = out.setValue(prop, next);
                    }
                } else if (valCls == Direction.Axis.class && swapXZ) {
                    Direction.Axis cur = (Direction.Axis) state.getValue(prop);
                    Direction.Axis next = (cur == Direction.Axis.X) ? Direction.Axis.Z
                            : (cur == Direction.Axis.Z) ? Direction.Axis.X : cur;
                    if (next != cur && prop.getPossibleValues().contains(next)) {
                        out = out.setValue(prop, next);
                    }
                } else if (prop instanceof BooleanProperty bp) {
                    switch (bp.getName().toLowerCase(Locale.ROOT)) {
                        case "north" -> propN = bp;
                        case "east" -> propE = bp;
                        case "south" -> propS = bp;
                        case "west" -> propW = bp;
                        default -> {
                        }
                    }
                } else if (prop instanceof EnumProperty ep && swapXZ
                        && "shape".equalsIgnoreCase(ep.getName())) {
                    // 扩展AE Plus 超级组装矩阵框架 shape=column_x <-> column_z
                    Object curVal = state.getValue(ep);
                    String curStr = curVal.toString().toLowerCase(Locale.ROOT);
                    String targetStr = "column_x".equals(curStr) ? "column_z"
                            : ("column_z".equals(curStr) ? "column_x" : null);
                    if (targetStr != null) {
                        for (Object cand : ep.getPossibleValues()) {
                            if (targetStr.equals(cand.toString().toLowerCase(Locale.ROOT))) {
                                out = out.setValue(ep, (Comparable) cand);
                                break;
                            }
                        }
                    }
                } else if (prop instanceof IntegerProperty ip
                        && "rotation".equalsIgnoreCase(ip.getName())
                        && ip.getPossibleValues().size() == 16) {
                    int cur = state.getValue(ip);
                    int next = rotation.rotate(cur, 16);
                    if (next != cur && ip.getPossibleValues().contains(next)) {
                        out = out.setValue(ip, next);
                    }
                }
            } catch (Throwable ignored) {
                // keep existing property value
            }
        }

        if (propN != null && propE != null && propS != null && propW != null) {
            boolean vN = state.getValue(propN);
            boolean vE = state.getValue(propE);
            boolean vS = state.getValue(propS);
            boolean vW = state.getValue(propW);
            switch (rotation) {
                case CLOCKWISE_90 -> out = out.setValue(propE, vN).setValue(propS, vE).setValue(propW, vS).setValue(propN, vW);
                case CLOCKWISE_180 -> out = out.setValue(propS, vN).setValue(propW, vE).setValue(propN, vS).setValue(propE, vW);
                case COUNTERCLOCKWISE_90 -> out = out.setValue(propW, vN).setValue(propN, vE).setValue(propE, vS).setValue(propS, vW);
                default -> {
                }
            }
        }
        return out;
    }

    /**
     * 安全设置方块的朝向属性（同时兼容 {@code DirectionProperty} 与 {@code EnumProperty<Direction>}）。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState withFacing(BlockState state, Direction dir) {
        if (state == null || state.isAir() || dir == null) {
            return state;
        }
        for (Property prop : state.getProperties()) {
            if (prop.getValueClass() == Direction.class
                    && prop.getName().toLowerCase(Locale.ROOT).contains("facing")
                    && prop.getPossibleValues().contains(dir)) {
                return state.setValue(prop, dir);
            }
        }
        for (Property prop : state.getProperties()) {
            if (prop.getValueClass() == Direction.class && prop.getPossibleValues().contains(dir)) {
                return state.setValue(prop, dir);
            }
        }
        return state;
    }

    /**
     * 校验世界内已有方块与蓝图期望方块在结构/朝向/几何属性上是否一致（忽略 formed/powered/lit/waterlogged 等运行态属性）。
     */
    public static boolean matchesStructuralState(@Nullable BlockState actual, @Nullable BlockState expected) {
        if (actual == null || expected == null) {
            return false;
        }
        if (actual.getBlock() != expected.getBlock()) {
            return false;
        }
        if (actual == expected) {
            return true;
        }
        for (Property<?> prop : expected.getProperties()) {
            if (!actual.hasProperty(prop)) {
                continue;
            }
            if (!isStructuralProperty(prop)) {
                continue;
            }
            if (!actual.getValue(prop).equals(expected.getValue(prop))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStructuralProperty(Property<?> prop) {
        Class<?> valCls = prop.getValueClass();
        if (valCls == Direction.class || valCls == Direction.Axis.class) {
            return true;
        }
        if (prop == StairBlock.HALF || prop == StairBlock.SHAPE || prop == SlabBlock.TYPE
                || prop == TrapDoorBlock.HALF || prop == TrapDoorBlock.OPEN
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.BED_PART
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.DOOR_HINGE
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.ATTACH_FACE
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.BELL_ATTACHMENT
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.ROTATION_16
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.RAIL_SHAPE
                || prop == net.minecraft.world.level.block.state.properties.BlockStateProperties.RAIL_SHAPE_STRAIGHT) {
            return true;
        }
        String name = prop.getName().toLowerCase(Locale.ROOT);
        if (name.equals("half") || name.equals("hinge") || name.equals("face")
                || name.equals("attachment") || name.equals("open") || name.equals("axis")) {
            return true;
        }
        if (name.equals("shape") && prop instanceof EnumProperty<?> ep) {
            for (Object v : ep.getPossibleValues()) {
                if ("column_x".equalsIgnoreCase(v.toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    public int rotatedSizeX(Rotation rotation) {
        return (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) ? this.sizeZ : this.sizeX;
    }

    public int rotatedSizeZ(Rotation rotation) {
        return (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) ? this.sizeX : this.sizeZ;
    }

    public static ResourceLocation itemId(Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    public static BlockState defaultState(ResourceLocation blockId) {
        Block block = BuiltInRegistries.BLOCK.get(blockId);
        return block != null ? block.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }
}
