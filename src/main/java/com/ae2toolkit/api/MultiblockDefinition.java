package com.ae2toolkit.api;

import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * 面向第三方模组与脚本的流式多方块蓝图定义构建器。
 *
 * <p>支持字符分层模板（{@code layers} + {@code key}）或显式坐标块列表，自动按 Minecraft 原生 i18n 解析名称与模组名，
 * 并可声明同类合法替换方块组供 3D 预览右键切换。</p>
 */
public final class MultiblockDefinition {
    private final ResourceLocation id;
    private final String modId;
    private final @Nullable String displayNameKey;
    private final @Nullable String fallbackDisplayName;
    private final ItemStack icon;
    private final String specialKind;
    private final List<MultiblockBlueprint.BlockEntry> blocks;
    private final List<List<Block>> replacementGroups;
    private final @Nullable ResourceLocation requiredItemId;
    private final boolean requiredItemVaultOnly;
    private final Map<ResourceLocation, BlockState> previewAfterOverrides;
    private final Map<ResourceLocation, BlockState> previewPoweredOverrides;

    private MultiblockDefinition(
            ResourceLocation id,
            String modId,
            @Nullable String displayNameKey,
            @Nullable String fallbackDisplayName,
            ItemStack icon,
            String specialKind,
            List<MultiblockBlueprint.BlockEntry> blocks,
            List<List<Block>> replacementGroups,
            @Nullable ResourceLocation requiredItemId,
            boolean requiredItemVaultOnly,
            Map<ResourceLocation, BlockState> previewAfterOverrides,
            Map<ResourceLocation, BlockState> previewPoweredOverrides
    ) {
        this.id = id;
        this.modId = modId;
        this.displayNameKey = displayNameKey;
        this.fallbackDisplayName = fallbackDisplayName;
        this.icon = icon;
        this.specialKind = specialKind;
        this.blocks = List.copyOf(blocks);
        this.replacementGroups = replacementGroups.stream().map(List::copyOf).toList();
        this.requiredItemId = requiredItemId;
        this.requiredItemVaultOnly = requiredItemVaultOnly;
        this.previewAfterOverrides = Map.copyOf(previewAfterOverrides);
        this.previewPoweredOverrides = Map.copyOf(previewPoweredOverrides);
    }

    public static Builder builder(ResourceLocation id) {
        return new Builder(id);
    }

    public ResourceLocation id() {
        return this.id;
    }

    public String modId() {
        return this.modId;
    }

    public List<List<Block>> replacementGroups() {
        return this.replacementGroups;
    }

    @Nullable
    public ResourceLocation requiredItemId() {
        return this.requiredItemId;
    }

    public boolean requiredItemVaultOnly() {
        return this.requiredItemVaultOnly;
    }

    public Map<ResourceLocation, BlockState> previewAfterOverrides() {
        return this.previewAfterOverrides;
    }

    public Map<ResourceLocation, BlockState> previewPoweredOverrides() {
        return this.previewPoweredOverrides;
    }

    @Nullable
    public MultiblockBlueprint toBlueprint() {
        if (this.blocks.isEmpty()) {
            return null;
        }
        String resolvedName = null;
        if (this.displayNameKey != null && !this.displayNameKey.isBlank()) {
            String tr = Component.translatable(this.displayNameKey).getString();
            if (!tr.equals(this.displayNameKey) && !tr.isBlank()) {
                resolvedName = tr;
            }
        }
        if (resolvedName == null || resolvedName.isBlank()) {
            if (this.fallbackDisplayName != null && !this.fallbackDisplayName.isBlank()) {
                resolvedName = this.fallbackDisplayName;
            } else {
                resolvedName = MultiblockCatalog.resolveGenericMultiblockName(this.modId, this.id.getPath(), this.icon);
            }
        }
        return new MultiblockBlueprint(
                this.id,
                this.modId,
                MultiblockCatalog.resolveModDisplayName(this.modId),
                resolvedName,
                this.icon,
                this.specialKind,
                this.blocks
        );
    }

    public static final class Builder {
        private final ResourceLocation id;
        private String modId;
        private @Nullable String displayNameKey;
        private @Nullable String fallbackDisplayName;
        private ItemStack icon = ItemStack.EMPTY;
        private String specialKind = "";
        private final Map<Character, BlockState> keyMap = new LinkedHashMap<>();
        private final List<List<String>> layers = new ArrayList<>();
        private final List<MultiblockBlueprint.BlockEntry> explicitBlocks = new ArrayList<>();
        private final List<List<Block>> replacementGroups = new ArrayList<>();
        private @Nullable ResourceLocation requiredItemId;
        private boolean requiredItemVaultOnly;
        private final Map<ResourceLocation, BlockState> previewAfterOverrides = new LinkedHashMap<>();
        private final Map<ResourceLocation, BlockState> previewPoweredOverrides = new LinkedHashMap<>();

        private Builder(ResourceLocation id) {
            this.id = Objects.requireNonNull(id, "id");
            this.modId = id.getNamespace();
        }

        public Builder modId(String modId) {
            if (modId != null && !modId.isBlank()) {
                this.modId = modId;
            }
            return this;
        }

        /**
         * 指定标准 i18n 翻译键（如 {@code "multiblock.mymod.fusion_forge"}），自动随玩家游戏语言切换。
         */
        public Builder displayNameKey(String translationKey) {
            this.displayNameKey = translationKey;
            return this;
        }

        /**
         * 指定翻译键缺失时的回退显示名称。
         */
        public Builder fallbackDisplayName(String name) {
            this.fallbackDisplayName = name;
            return this;
        }

        public Builder icon(ItemStack icon) {
            this.icon = icon != null ? icon.copy() : ItemStack.EMPTY;
            return this;
        }

        public Builder icon(Block block) {
            this.icon = block != null && block != Blocks.AIR ? new ItemStack(block) : ItemStack.EMPTY;
            return this;
        }

        public Builder specialKind(String specialKind) {
            this.specialKind = specialKind != null ? specialKind : "";
            return this;
        }

        public Builder key(char symbol, Block block) {
            if (block != null && block != Blocks.AIR) {
                this.keyMap.put(symbol, block.defaultBlockState());
            }
            return this;
        }

        public Builder key(char symbol, BlockState state) {
            if (state != null && !state.isAir()) {
                this.keyMap.put(symbol, state);
            }
            return this;
        }

        public Builder key(char symbol, ResourceLocation blockId) {
            Block b = BuiltInRegistries.BLOCK.get(blockId);
            if (b != Blocks.AIR) {
                this.keyMap.put(symbol, b.defaultBlockState());
            }
            return this;
        }

        /**
         * 从下往上依次追加一层（每层为 Z 方向的字符串行数组，行内每个字符沿 X 方向排列）。
         */
        public Builder layer(String... rows) {
            if (rows != null && rows.length > 0) {
                this.layers.add(List.of(rows));
            }
            return this;
        }

        public Builder block(int x, int y, int z, BlockState state) {
            if (state != null && !state.isAir()) {
                this.explicitBlocks.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), state));
            }
            return this;
        }

        public Builder block(int x, int y, int z, Block block) {
            if (block != null && block != Blocks.AIR) {
                this.explicitBlocks.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), block.defaultBlockState()));
            }
            return this;
        }

        /**
         * 声明一组允许在 3D 预览中右键互换的合法同类方块（如不同等级线圈、外壳或端口）。
         */
        public Builder replaceableGroup(List<Block> blocks) {
            if (blocks != null && blocks.size() > 1) {
                List<Block> clean = new ArrayList<>();
                for (Block b : blocks) {
                    if (b != null && b != Blocks.AIR && !clean.contains(b)) {
                        clean.add(b);
                    }
                }
                if (clean.size() > 1) {
                    this.replacementGroups.add(clean);
                }
            }
            return this;
        }

        /**
         * 声明建造此多方块所需的工具物品（可选：是否必须存放在构筑器工具库中）。
         */
        public Builder requiredItem(ResourceLocation itemId, boolean vaultOnly) {
            this.requiredItemId = itemId;
            this.requiredItemVaultOnly = vaultOnly;
            return this;
        }

        /**
         * 声明「构筑后」3D 预览模式下的方块替换状态。
         */
        public Builder previewAfter(Block sourceBlock, BlockState formedState) {
            if (sourceBlock != null && sourceBlock != Blocks.AIR && formedState != null && !formedState.isAir()) {
                this.previewAfterOverrides.put(BuiltInRegistries.BLOCK.getKey(sourceBlock), formedState);
            }
            return this;
        }

        /**
         * 声明「通电效果」3D 预览模式下的方块替换状态。
         */
        public Builder previewPowered(Block sourceBlock, BlockState poweredState) {
            if (sourceBlock != null && sourceBlock != Blocks.AIR && poweredState != null && !poweredState.isAir()) {
                this.previewPoweredOverrides.put(BuiltInRegistries.BLOCK.getKey(sourceBlock), poweredState);
            }
            return this;
        }

        public MultiblockDefinition build() {
            List<MultiblockBlueprint.BlockEntry> all = new ArrayList<>(this.explicitBlocks);
            for (int y = 0; y < this.layers.size(); y++) {
                List<String> rows = this.layers.get(y);
                for (int z = 0; z < rows.size(); z++) {
                    String row = rows.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        char ch = row.charAt(x);
                        if (ch == ' ' || ch == '_') continue;
                        BlockState st = this.keyMap.get(ch);
                        if (st != null && !st.isAir()) {
                            all.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                        }
                    }
                }
            }
            return new MultiblockDefinition(
                    this.id,
                    this.modId,
                    this.displayNameKey,
                    this.fallbackDisplayName,
                    this.icon,
                    this.specialKind,
                    all,
                    this.replacementGroups,
                    this.requiredItemId,
                    this.requiredItemVaultOnly,
                    this.previewAfterOverrides,
                    this.previewPoweredOverrides
            );
        }
    }
}
