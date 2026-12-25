package com.ae2toolkit.compat.neoecoae;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.stacks.AEKey;
import appeng.crafting.inv.ListCraftingInventory;
import cn.dancingsnow.neoecoae.blocks.entity.computation.ECOComputationSystemBlockEntity;
import cn.dancingsnow.neoecoae.blocks.entity.computation.ECOComputationThreadingCoreBlockEntity;
import cn.dancingsnow.neoecoae.crafting.execution.ECOCraftingCPU;
import cn.dancingsnow.neoecoae.crafting.execution.ECOCraftingCPULogic;
import cn.dancingsnow.neoecoae.crafting.execution.ExecutingCraftingJob;
import cn.dancingsnow.neoecoae.multiblock.cluster.NEComputationCluster;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.module.craft.CraftCpuAdapter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * NeoEcoAE ECOCraftingCPU 的类型化内部检查器（仅在确认 neoecoae 已加载后由 NeoEcoCraftCpuAdapter 触发类加载）。
 * 真实类/方法/字段签名核实见 docs/API_NOTES.md §14 与 ref/neoecoae。
 */
final class NeoEcoCpuInspector {
    private static volatile Field jobTasksField;
    private static volatile Field jobPlayerIdField;
    private static volatile Field jobWaitingForField;
    private static volatile Field jobRemainingField;
    private static volatile Field jobSuspendedField;
    private static volatile boolean jobFieldsResolved;

    private static volatile Field taskProgressValueField;
    private static volatile Field taskProgressExactRemainingField;
    private static volatile boolean taskProgressFieldsResolved;

    private NeoEcoCpuInspector() {
    }

    static Optional<CraftCpuAdapter.CpuInspection> inspectConcrete(ICraftingCPU rawCpu, @Nullable IGrid grid) {
        if (!(rawCpu instanceof ECOCraftingCPU ecoCpu)) {
            return Optional.empty();
        }

        ECOCraftingCPULogic logic = ecoCpu.getLogic();
        ServerLevel serverLevel = resolveLevel(ecoCpu);
        BlockPos anchorPos = resolveAnchorPos(ecoCpu);

        if (logic == null) {
            boolean busy = ecoCpu.isBusy();
            return Optional.of(new CraftCpuAdapter.CpuInspection(
                    false, false, 0L, 0L, null, null,
                    Map.of(), Map.of(), serverLevel, anchorPos,
                    busy,
                    busy ? "NeoEcoAE ECOCraftingCPULogic unavailable; fallback to provider-side rules" : ""
            ));
        }

        boolean hasJob = logic.hasJob();
        boolean suspended = logic.isJobSuspended();
        boolean cantStore = logic.isCantStoreItems();
        long lastModified = logic.getLastModifiedOnTick();
        long remainingAmount = Math.max(0L, logic.getRemainingJobOutputAmount());
        ICraftingLink lastLink = logic.getLastLink();
        UUID linkId = lastLink != null ? lastLink.getCraftingID() : null;
        String permanentError = logic.getPermanentExecutionError();

        // 优先使用 ECOCraftingCPULogic 公开 API 读取 waitingFor
        Map<AEKey, Long> waitingMap = readPublicWaitingFor(logic);

        ExecutingCraftingJob job = logic.getJob();
        if (job == null) {
            String note = buildDegradedNote(
                    hasJob ? "NeoEcoAE job internals unavailable; fallback to provider-side rules" : "",
                    permanentError
            );
            boolean degraded = hasJob || (permanentError != null && !permanentError.isBlank());
            return Optional.of(new CraftCpuAdapter.CpuInspection(
                    suspended, cantStore, lastModified, remainingAmount, null, linkId,
                    waitingMap, Map.of(), serverLevel, anchorPos,
                    degraded, note
            ));
        }

        ensureJobFields();

        Integer playerId = readJobPlayerId(job);
        boolean jobSuspended = suspended || readJobSuspended(job);
        if (remainingAmount <= 0L) {
            long reflectedRemaining = readJobRemaining(job);
            if (reflectedRemaining > 0L) {
                remainingAmount = reflectedRemaining;
            }
        }

        if (waitingMap.isEmpty()) {
            ListCraftingInventory waitingInv = readJobWaitingFor(job);
            if (waitingInv != null && waitingInv.list != null) {
                for (Object2LongMap.Entry<AEKey> entry : waitingInv.list) {
                    if (entry.getLongValue() > 0L) {
                        waitingMap.put(entry.getKey(), entry.getLongValue());
                    }
                }
            }
        }

        boolean degraded = false;
        String baseNote = "";
        Map<IPatternDetails, Long> pendingTasks = new LinkedHashMap<>();
        Map<IPatternDetails, ?> rawTasks = readJobTasks(job);
        if (rawTasks != null) {
            for (Map.Entry<IPatternDetails, ?> entry : rawTasks.entrySet()) {
                IPatternDetails pattern = entry.getKey();
                if (pattern == null) {
                    continue;
                }
                long count = readTaskProgressRemaining(entry.getValue());
                if (count > 0L) {
                    pendingTasks.put(pattern, count);
                }
            }
        } else {
            degraded = true;
            baseNote = "NeoEcoAE ExecutingCraftingJob.tasks unavailable; fallback to provider-side rules";
        }

        if (permanentError != null && !permanentError.isBlank()) {
            degraded = true;
        }
        String finalNote = buildDegradedNote(baseNote, permanentError);

        return Optional.of(new CraftCpuAdapter.CpuInspection(
                jobSuspended,
                cantStore,
                lastModified,
                remainingAmount,
                playerId,
                linkId,
                waitingMap,
                pendingTasks,
                serverLevel,
                anchorPos,
                degraded,
                finalNote
        ));
    }

    private static Map<AEKey, Long> readPublicWaitingFor(ECOCraftingCPULogic logic) {
        Map<AEKey, Long> waitingMap = new LinkedHashMap<>();
        try {
            Set<AEKey> keys = new LinkedHashSet<>();
            logic.getAllWaitingFor(keys);
            for (AEKey key : keys) {
                if (key == null) {
                    continue;
                }
                long amt = logic.getWaitingFor(key);
                if (amt > 0L) {
                    waitingMap.put(key, amt);
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("compat.neoecoae.waitingFor",
                    "Failed to read ECOCraftingCPULogic waitingFor", t);
        }
        return waitingMap;
    }

    @Nullable
    private static ServerLevel resolveLevel(ECOCraftingCPU ecoCpu) {
        try {
            Level level = ecoCpu.getLevel();
            if (level instanceof ServerLevel sl) {
                return sl;
            }
            Object ownerObj = ecoCpu.getOwner();
            if (ownerObj instanceof net.minecraft.world.level.block.entity.BlockEntity be
                    && be.getLevel() instanceof ServerLevel sl) {
                return sl;
            }
        } catch (Throwable ignored) {
            // fallback null
        }
        return null;
    }

    @Nullable
    private static BlockPos resolveAnchorPos(ECOCraftingCPU ecoCpu) {
        try {
            Object ownerObj = ecoCpu.getOwner();
            if (ownerObj instanceof net.minecraft.world.level.block.entity.BlockEntity be) {
                return be.getBlockPos().immutable();
            }
            NEComputationCluster cluster = ecoCpu.getCluster();
            if (cluster != null) {
                Object controllerObj = cluster.getController();
                if (controllerObj instanceof net.minecraft.world.level.block.entity.BlockEntity be) {
                    return be.getBlockPos().immutable();
                }
            }
        } catch (Throwable ignored) {
            // fallback null
        }
        return null;
    }

    private static String buildDegradedNote(String baseNote, @Nullable String permanentError) {
        boolean hasBase = baseNote != null && !baseNote.isBlank();
        boolean hasErr = permanentError != null && !permanentError.isBlank();
        if (hasBase && hasErr) {
            return baseNote + " | permanentExecutionError=" + permanentError;
        }
        if (hasErr) {
            return "NeoEcoAE permanentExecutionError: " + permanentError;
        }
        return hasBase ? baseNote : "";
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static Map<IPatternDetails, ?> readJobTasks(ExecutingCraftingJob job) {
        Field f = jobTasksField;
        if (f == null) {
            return null;
        }
        try {
            return (Map<IPatternDetails, ?>) f.get(job);
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("compat.neoecoae.reflect.tasks", "Failed to read NeoEcoAE job.tasks", t);
            return null;
        }
    }

    @Nullable
    private static Integer readJobPlayerId(ExecutingCraftingJob job) {
        Field f = jobPlayerIdField;
        if (f == null) {
            return null;
        }
        try {
            return (Integer) f.get(job);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static ListCraftingInventory readJobWaitingFor(ExecutingCraftingJob job) {
        Field f = jobWaitingForField;
        if (f == null) {
            return null;
        }
        try {
            return (ListCraftingInventory) f.get(job);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long readJobRemaining(ExecutingCraftingJob job) {
        Field f = jobRemainingField;
        if (f == null) {
            return 0L;
        }
        try {
            return Math.max(0L, f.getLong(job));
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean readJobSuspended(ExecutingCraftingJob job) {
        Field f = jobSuspendedField;
        if (f == null) {
            return false;
        }
        try {
            return f.getBoolean(job);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static long readTaskProgressRemaining(@Nullable Object taskProgress) {
        if (taskProgress == null) {
            return 0L;
        }
        long value = 0L;
        if (taskProgress instanceof cn.dancingsnow.neoecoae.api.me.ExecutingCraftingJob.TaskProgress apiProgress) {
            value = Math.max(0L, apiProgress.value);
        } else {
            ensureTaskProgressFields(taskProgress.getClass());
            Field vf = taskProgressValueField;
            if (vf != null) {
                try {
                    value = Math.max(0L, vf.getLong(taskProgress));
                } catch (Throwable ignored) {
                    value = 0L;
                }
            }
        }

        // 若启用了 exactOrder，读取 BigInteger exactRemaining 做上限饱和校验
        ensureTaskProgressFields(taskProgress.getClass());
        Field ef = taskProgressExactRemainingField;
        if (ef != null) {
            try {
                Object exactObj = ef.get(taskProgress);
                if (exactObj instanceof BigInteger exact && exact.signum() > 0) {
                    if (exact.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) >= 0) {
                        return Long.MAX_VALUE;
                    }
                    return Math.max(value, exact.longValue());
                }
            } catch (Throwable ignored) {
                // keep value
            }
        }
        return value;
    }

    private static void ensureJobFields() {
        if (jobFieldsResolved) {
            return;
        }
        synchronized (NeoEcoCpuInspector.class) {
            if (jobFieldsResolved) {
                return;
            }
            jobTasksField = resolveDeclaredField(ExecutingCraftingJob.class, "tasks");
            jobPlayerIdField = resolveDeclaredField(ExecutingCraftingJob.class, "playerId");
            jobWaitingForField = resolveDeclaredField(ExecutingCraftingJob.class, "waitingFor");
            jobRemainingField = resolveDeclaredField(ExecutingCraftingJob.class, "remainingAmount");
            jobSuspendedField = resolveDeclaredField(ExecutingCraftingJob.class, "suspended");
            jobFieldsResolved = true;
        }
    }

    private static void ensureTaskProgressFields(Class<?> progressClass) {
        if (taskProgressFieldsResolved) {
            return;
        }
        synchronized (NeoEcoCpuInspector.class) {
            if (taskProgressFieldsResolved) {
                return;
            }
            taskProgressExactRemainingField = resolveFieldInHierarchy(progressClass, "exactRemaining");
            taskProgressValueField = resolveFieldInHierarchy(progressClass, "value");
            taskProgressFieldsResolved = true;
        }
    }

    @Nullable
    private static Field resolveDeclaredField(Class<?> owner, String fieldName) {
        try {
            Field f = owner.getDeclaredField(fieldName);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("compat.neoecoae.field." + fieldName,
                    "Failed to locate NeoEcoAE ExecutingCraftingJob#" + fieldName, t);
            return null;
        }
    }

    @Nullable
    private static Field resolveFieldInHierarchy(Class<?> clazz, String fieldName) {
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }
}
