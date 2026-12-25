package com.ae2toolkit.module.p2p;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端 P2P 端点自定义名称持久化存储（SavedData，存档位于主世界 data/ae2toolkit_p2p_names.dat）。
 * 既作为 AEBasePart#customName 原生写入的降级/同步备份，也为区块卸载期间与 Jade 悬停展示提供统一名称索引。
 */
public final class P2PNameStore extends SavedData {
    public static final String DATA_NAME = "ae2toolkit_p2p_names";
    private static final String TAG_NAMES = "names";

    private static final SavedData.Factory<P2PNameStore> FACTORY =
            new SavedData.Factory<>(P2PNameStore::new, P2PNameStore::load, null);

    private final Map<String, String> names = new ConcurrentHashMap<>();

    public P2PNameStore() {
    }

    /**
     * 获取当前服务端主世界对应的 P2PNameStore 实例（按需懒加载创建）。
     */
    public static P2PNameStore get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /**
     * 构造端点唯一键：{@code dim|x,y,z|side}（无朝向时 side 为 {@code none}）。
     */
    public static String keyOf(ResourceLocation dim, BlockPos pos, @Nullable Direction side) {
        Objects.requireNonNull(dim, "dim");
        Objects.requireNonNull(pos, "pos");
        return dim + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ()
                + "|" + (side == null ? "none" : side.getName());
    }

    /**
     * 读取指定 P2P 端点的存储名称。
     */
    public Optional<String> getName(ResourceLocation dim, BlockPos pos, @Nullable Direction side) {
        String value = this.names.get(keyOf(dim, pos, side));
        return (value == null || value.isBlank()) ? Optional.empty() : Optional.of(value);
    }

    /**
     * 写入或清除指定 P2P 端点的名称（自动 trim；空白字符串将移除条目并标记脏盘）。
     */
    public void setName(ResourceLocation dim, BlockPos pos, @Nullable Direction side, @Nullable String name) {
        String key = keyOf(dim, pos, side);
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            this.names.remove(key);
        } else {
            this.names.put(key, trimmed);
        }
        setDirty();
    }

    /**
     * 返回全部名称条目的不可变快照（供单元测试与 Jade 集成读取）。
     */
    public Map<String, String> snapshotAll() {
        return Map.copyOf(this.names);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag namesTag = new CompoundTag();
        List<String> sortedKeys = new ArrayList<>(this.names.keySet());
        Collections.sort(sortedKeys);
        for (String key : sortedKeys) {
            String value = this.names.get(key);
            if (value != null && !value.isBlank()) {
                namesTag.putString(key, value);
            }
        }
        tag.put(TAG_NAMES, namesTag);
        return tag;
    }

    /**
     * 从 NBT 反序列化 P2PNameStore。
     */
    public static P2PNameStore load(CompoundTag tag, HolderLookup.Provider registries) {
        P2PNameStore store = new P2PNameStore();
        if (tag != null && tag.contains(TAG_NAMES, Tag.TAG_COMPOUND)) {
            CompoundTag namesTag = tag.getCompound(TAG_NAMES);
            for (String key : namesTag.getAllKeys()) {
                String value = namesTag.getString(key).trim();
                if (!value.isEmpty()) {
                    store.names.put(key, value);
                }
            }
        }
        return store;
    }
}
