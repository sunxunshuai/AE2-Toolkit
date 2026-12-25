package com.ae2toolkit.compat.extendedae;

import appeng.api.networking.crafting.ICraftingProvider;
import com.glodblock.github.extendedae.common.me.matrix.ClusterAssemblerMatrix;
import com.glodblock.github.extendedae.common.tileentities.matrix.TileAssemblerMatrixBase;
import com.glodblock.github.extendedae.common.tileentities.matrix.TileAssemblerMatrixCrafter;
import com.glodblock.github.extendedae.common.tileentities.matrix.TileAssemblerMatrixPattern;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.module.craft.StuckContext;
import java.lang.reflect.Field;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * ExtendedAE 样板总成矩阵（TileAssemblerMatrixPattern / ClusterAssemblerMatrix）类型化只读体检器。
 * 仅在确认 extendedae 已加载且对象匹配 TileAssemblerMatrixPattern 后由 ExtendedAeCompat 触发类加载。
 */
final class AssemblerMatrixInspector {
    private static final long CRAFTER_MAX_BUFFER = 128L;

    private static volatile Field crafterOutputBufferField;
    private static volatile Field outputBufferSizeField;
    private static volatile boolean bufferFieldsResolved;

    private AssemblerMatrixInspector() {
    }

    static Optional<ExtendedAeCompat.AssemblerMatrixStatus> readStatus(ICraftingProvider provider) {
        if (!(provider instanceof TileAssemblerMatrixPattern patternTile)) {
            return Optional.empty();
        }
        ClusterAssemblerMatrix cluster = patternTile.getCluster();
        boolean formed = patternTile.isFormed() && cluster != null && !cluster.isDestroyed();
        boolean nodeActive = formed && patternTile.isActive();
        boolean busy = patternTile.isBusy();

        if (!formed) {
            return Optional.of(new ExtendedAeCompat.AssemblerMatrixStatus(
                    false, false, true, 0, 0, 0, 0, 0L, 0
            ));
        }

        CrafterAggregate agg = aggregateCrafters(cluster);
        int busyThreads = Math.max(0, cluster.getBusyCrafterAmount());
        int speedCores = Math.max(0, cluster.getSpeedCore());

        return Optional.of(new ExtendedAeCompat.AssemblerMatrixStatus(
                true,
                nodeActive,
                busy,
                agg.crafterCount(),
                agg.totalThreads(),
                busyThreads,
                speedCores,
                agg.bufferedOutputs(),
                agg.congestedCrafters()
        ));
    }

    static Optional<StuckContext.ProviderView> inspectAsProviderView(ICraftingProvider provider) {
        if (!(provider instanceof TileAssemblerMatrixPattern patternTile)) {
            return Optional.empty();
        }
        Level level = patternTile.getLevel();
        if (level == null) {
            return Optional.empty();
        }

        BlockPos pos = patternTile.getBlockPos().immutable();
        ResourceLocation dim = level.dimension().location();
        boolean chunkLoaded = level.isLoaded(pos);
        ClusterAssemblerMatrix cluster = patternTile.getCluster();
        boolean formed = patternTile.isFormed() && cluster != null && !cluster.isDestroyed();
        boolean nodeActive = formed && patternTile.isActive();

        String baseName = resolveBaseName(patternTile, cluster);
        if (!formed) {
            String label = baseName + " [unformed]";
            return Optional.of(new StuckContext.ProviderView(
                    dim, pos, null, label, chunkLoaded, false, false,
                    "MATRIX_UNFORMED", 0, false, List.of()
            ));
        }

        CrafterAggregate agg = aggregateCrafters(cluster);
        int busyThreads = Math.max(0, cluster.getBusyCrafterAmount());
        boolean busy = cluster.isBusy();

        StringBuilder labelBuilder = new StringBuilder(baseName)
                .append(" [threads ")
                .append(busyThreads)
                .append('/')
                .append(agg.totalThreads());
        if (agg.bufferedOutputs() > 0L) {
            labelBuilder.append(", buf=").append(agg.bufferedOutputs());
        }
        labelBuilder.append(']');

        String lockReason = agg.crafterCount() <= 0 ? "NO_CRAFTER_CORE" : "NONE";
        int sendBufferSize = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, agg.bufferedOutputs()));
        boolean sendBufferStuck = agg.congestedCrafters() > 0;

        BlockPos targetPos = agg.firstCrafterPos() != null ? agg.firstCrafterPos() : pos;
        String targetLabel = "Assembler Matrix Crafters (" + busyThreads + "/" + agg.totalThreads() + ")";
        StuckContext.TargetView syntheticTarget = new StuckContext.TargetView(
                dim,
                targetPos,
                Direction.UP,
                targetLabel,
                chunkLoaded,
                agg.crafterCount() > 0,
                true,
                !busy,
                false,
                false,
                0,
                0
        );

        return Optional.of(new StuckContext.ProviderView(
                dim,
                pos,
                null,
                labelBuilder.toString(),
                chunkLoaded,
                nodeActive,
                false,
                lockReason,
                sendBufferSize,
                sendBufferStuck,
                List.of(syntheticTarget)
        ));
    }

    private record CrafterAggregate(
            int crafterCount,
            int totalThreads,
            long bufferedOutputs,
            int congestedCrafters,
            @Nullable BlockPos firstCrafterPos
    ) {
    }

    private static CrafterAggregate aggregateCrafters(ClusterAssemblerMatrix cluster) {
        int crafterCount = 0;
        long bufferedOutputs = 0L;
        int congestedCrafters = 0;
        BlockPos firstCrafterPos = null;

        Iterator<TileAssemblerMatrixBase> it = cluster.getBlockEntities();
        while (it != null && it.hasNext()) {
            TileAssemblerMatrixBase tile = it.next();
            if (tile instanceof TileAssemblerMatrixCrafter crafter) {
                crafterCount++;
                if (firstCrafterPos == null) {
                    firstCrafterPos = crafter.getBlockPos().immutable();
                }
                long bufSize = readCrafterOutputBufferSize(crafter);
                if (bufSize > 0L) {
                    bufferedOutputs += bufSize;
                }
                if (bufSize > CRAFTER_MAX_BUFFER) {
                    congestedCrafters++;
                }
            }
        }

        int totalThreads = crafterCount * TileAssemblerMatrixCrafter.MAX_THREAD;
        return new CrafterAggregate(crafterCount, totalThreads, bufferedOutputs, congestedCrafters, firstCrafterPos);
    }

    private static String resolveBaseName(TileAssemblerMatrixPattern tile, @Nullable ClusterAssemblerMatrix cluster) {
        try {
            if (cluster != null) {
                Component clusterName = cluster.getName();
                if (clusterName != null && !clusterName.getString().isBlank()) {
                    return clusterName.getString();
                }
            }
            if (tile.hasCustomName() && tile.getCustomName() != null) {
                String tileName = tile.getCustomName().getString();
                if (!tileName.isBlank()) {
                    return tileName;
                }
            }
        } catch (Throwable ignored) {
            // fallback below
        }
        return "Assembler Matrix";
    }

    /**
     * 通过一次性缓存反射读取 TileAssemblerMatrixCrafter.outputBuffer.size（失败降级返回 0，绝不崩溃）。
     */
    private static long readCrafterOutputBufferSize(TileAssemblerMatrixCrafter crafter) {
        ensureBufferFields();
        Field bufField = crafterOutputBufferField;
        Field sizeField = outputBufferSizeField;
        if (bufField == null || sizeField == null) {
            return 0L;
        }
        try {
            Object buf = bufField.get(crafter);
            if (buf == null) {
                return 0L;
            }
            return Math.max(0L, sizeField.getLong(buf));
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("compat.extendedae.matrixBufferRead",
                    "Failed to read TileAssemblerMatrixCrafter outputBuffer size", t);
            return 0L;
        }
    }

    private static void ensureBufferFields() {
        if (bufferFieldsResolved) {
            return;
        }
        synchronized (AssemblerMatrixInspector.class) {
            if (bufferFieldsResolved) {
                return;
            }
            try {
                Field fBuf = TileAssemblerMatrixCrafter.class.getDeclaredField("outputBuffer");
                fBuf.setAccessible(true);
                Field fSize = fBuf.getType().getDeclaredField("size");
                fSize.setAccessible(true);
                crafterOutputBufferField = fBuf;
                outputBufferSizeField = fSize;
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("compat.extendedae.matrixBufferReflect",
                        "Failed to locate TileAssemblerMatrixCrafter#outputBuffer.size; buffer diagnostics degraded", t);
            } finally {
                bufferFieldsResolved = true;
            }
        }
    }
}
