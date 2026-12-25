package com.ae2toolkit.core.ae2access;

import appeng.api.config.Actionable;
import appeng.api.config.LockCraftingMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.ICraftingMachine;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.crafting.execution.CraftingCpuLogic;
import appeng.crafting.execution.ExecutingCraftingJob;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.helpers.InterfaceLogicHost;
import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.helpers.patternprovider.PatternProviderTarget;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.service.CraftingService;
import com.ae2toolkit.mixin.CraftingCpuLogicAccessor;
import com.ae2toolkit.mixin.ExecutingCraftingJobAccessor;
import com.ae2toolkit.mixin.PatternProviderLogicAccessor;
import com.ae2toolkit.module.craft.CraftCpuAdapter;
import com.ae2toolkit.module.craft.StuckContext;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import org.jetbrains.annotations.Nullable;

/**
 * 集中封装 AE2 合成 CPU 与样板供应器的只读内部访问（L1 Accessor + 缓存反射回退）。
 * 所有目标容量检测严格使用 Actionable.SIMULATE，绝不修改任何容器或 AE2 内部状态。
 * 真实签名核实记录见 docs/API_NOTES.md §8~§10。
 */
public final class Ae2CraftAccess {
    private static final ResourceLocation UNKNOWN_DIM = ResourceLocation.fromNamespaceAndPath("minecraft", "unknown");

    // 一次性缓存反射字段（用于 Accessor 缺失或 package-private 内部类 TaskProgress.value）
    private static volatile Field taskProgressValueField;
    private static volatile boolean taskProgressFieldResolved;

    private static volatile Field cpuLogicJobField;
    private static volatile Field jobWaitingForField;
    private static volatile Field jobTasksField;
    private static volatile Field jobRemainingField;
    private static volatile Field jobPlayerIdField;
    private static volatile Field jobSuspendedField;
    private static volatile boolean jobFieldsResolved;

    private static volatile Field ppHostField;
    private static volatile Field ppMainNodeField;
    private static volatile Field ppActionSourceField;
    private static volatile Field ppPatternInputsField;
    private static volatile Field ppSendListField;
    private static volatile boolean ppFieldsResolved;

    private Ae2CraftAccess() {
    }

    /**
     * 默认 AE2 原版 CraftingCPUCluster 适配器。
     */
    public static final CraftCpuAdapter AE2_DEFAULT_ADAPTER = new CraftCpuAdapter() {
        @Override
        public boolean supports(ICraftingCPU cpu) {
            return cpu instanceof CraftingCPUCluster;
        }

        @Override
        public Optional<CpuInspection> inspect(ICraftingCPU cpu, IGrid grid) {
            if (!(cpu instanceof CraftingCPUCluster cluster)) {
                return Optional.empty();
            }
            return readClusterDetails(cluster);
        }
    };

    /**
     * 读取原版 CraftingCPUCluster 的只读执行状态。
     */
    public static Optional<CraftCpuAdapter.CpuInspection> readClusterDetails(CraftingCPUCluster cluster) {
        try {
            CraftingCpuLogic logic = cluster.craftingLogic;
            if (logic == null) {
                return Optional.empty();
            }
            ServerLevel level = cluster.getLevel() instanceof ServerLevel sl ? sl : null;
            BlockPos anchor = cluster.getBoundsMin();
            boolean cantStore = logic.isCantStoreItems();
            boolean suspended = logic.isJobSuspended();
            long lastModified = logic.getLastModifiedOnTick();
            UUID linkId = logic.getLastLink() != null ? logic.getLastLink().getCraftingID() : null;

            ExecutingCraftingJob job = readJob(logic);
            if (job == null) {
                return Optional.of(new CraftCpuAdapter.CpuInspection(
                        suspended, cantStore, lastModified, 0L, null, linkId,
                        Map.of(), Map.of(), level, anchor,
                        logic.hasJob(), logic.hasJob() ? "ExecutingCraftingJob accessor unavailable" : ""
                ));
            }

            boolean degraded = false;
            String degradedNote = "";

            long remaining = readJobRemaining(job);
            Integer playerId = readJobPlayerId(job);
            boolean jobSuspended = suspended || readJobSuspended(job);

            Map<AEKey, Long> waitingMap = new LinkedHashMap<>();
            ListCraftingInventory waitingInv = readJobWaitingFor(job);
            if (waitingInv != null) {
                for (Object2LongMap.Entry<AEKey> entry : waitingInv.list) {
                    if (entry.getLongValue() > 0L) {
                        waitingMap.put(entry.getKey(), entry.getLongValue());
                    }
                }
            } else {
                // 回退公开 API getAllWaitingFor + getWaitingFor
                Set<AEKey> keys = new java.util.LinkedHashSet<>();
                logic.getAllWaitingFor(keys);
                for (AEKey k : keys) {
                    long amt = logic.getWaitingFor(k);
                    if (amt > 0L) {
                        waitingMap.put(k, amt);
                    }
                }
            }

            Map<IPatternDetails, Long> pendingTasks = new LinkedHashMap<>();
            Map<IPatternDetails, ?> rawTasks = readJobTasks(job);
            if (rawTasks != null) {
                for (Map.Entry<IPatternDetails, ?> entry : rawTasks.entrySet()) {
                    long count = readTaskProgressValue(entry.getValue());
                    if (count > 0L) {
                        pendingTasks.put(entry.getKey(), count);
                    }
                }
            } else {
                degraded = true;
                degradedNote = "ExecutingCraftingJob.tasks unavailable";
            }

            return Optional.of(new CraftCpuAdapter.CpuInspection(
                    jobSuspended, cantStore, lastModified, remaining, playerId, linkId,
                    waitingMap, pendingTasks, level, anchor, degraded, degradedNote
            ));
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.readCluster", "Failed to read CraftingCPUCluster details", t);
            return Optional.empty();
        }
    }

    /**
     * 安全获取持有指定样板的全部 ICraftingProvider。
     * 严格完整遍历 CraftingProviderList 拷贝到 ArrayList，绝不中途 break，避免干扰 AE2 内部轮询游标（API_NOTES §9 / R6）。
     */
    public static List<ICraftingProvider> getProvidersForPattern(IGrid grid, IPatternDetails pattern) {
        try {
            ICraftingService service = grid.getCraftingService();
            if (service instanceof CraftingService craftingService) {
                Iterable<ICraftingProvider> iterable = craftingService.getProviders(pattern);
                if (iterable == null) {
                    return Collections.emptyList();
                }
                List<ICraftingProvider> copy = new ArrayList<>();
                for (ICraftingProvider provider : iterable) {
                    if (provider != null) {
                        copy.add(provider);
                    }
                }
                return copy;
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.getProviders", "Failed to read CraftingService#getProviders", t);
        }
        return Collections.emptyList();
    }

    /**
     * 从任意 ICraftingProvider 中提取其关联的 PatternProviderLogic（兼容原版与 ExtendedAE 方块/面板形态）。
     */
    public static Optional<PatternProviderLogic> asPatternProviderLogic(ICraftingProvider provider) {
        if (provider instanceof PatternProviderLogic logic) {
            return Optional.of(logic);
        }
        if (provider instanceof PatternProviderLogicHost host) {
            return Optional.ofNullable(host.getLogic());
        }
        return Optional.empty();
    }

    /**
     * 对单个 PatternProviderLogic 进行只读 + SIMULATE 体检，构建不可变 ProviderView。
     */
    public static Optional<StuckContext.ProviderView> inspectPatternProvider(
            PatternProviderLogic logic,
            @Nullable IPatternDetails pattern,
            boolean sendBufferStuck
    ) {
        try {
            PatternProviderLogicHost host = readProviderHost(logic);
            IManagedGridNode mainNode = readProviderMainNode(logic);
            IActionSource actionSource = readProviderActionSource(logic);
            Set<AEKey> patternInputs = readProviderPatternInputs(logic);
            List<GenericStack> sendList = readProviderSendList(logic);

            if (host == null) {
                return Optional.empty();
            }
            BlockEntity be = host.getBlockEntity();
            if (be == null || be.getLevel() == null) {
                return Optional.empty();
            }
            Level level = be.getLevel();
            BlockPos pos = be.getBlockPos().immutable();
            ResourceLocation dim = level.dimension().location();
            boolean chunkLoaded = level.isLoaded(pos);

            IGridNode node = mainNode != null ? mainNode.getNode() : null;
            boolean nodeActive = node != null ? node.isActive() : (mainNode != null && mainNode.isActive());
            Direction partSide = node != null ? Ae2GridAccess.getNodeSide(node).orElse(null) : null;
            String label = resolveProviderLabel(host, node, pos);

            boolean blocking = logic.isBlocking();
            LockCraftingMode lockMode = logic.getCraftingLockedReason();
            String lockReason = lockMode != null ? lockMode.name() : "NONE";
            int sendSize = sendList != null ? sendList.size() : (logic.isBusy() ? 1 : 0);

            List<StuckContext.TargetView> targetViews = new ArrayList<>();
            if (chunkLoaded && level instanceof ServerLevel serverLevel) {
                Set<Direction> activeSides = computeActiveSides(host, node);
                for (Direction dir : activeSides) {
                    targetViews.add(inspectTargetSide(
                            serverLevel, pos, dir, actionSource, patternInputs, pattern
                    ));
                }
            }

            return Optional.of(new StuckContext.ProviderView(
                    dim, pos, partSide, label, chunkLoaded, nodeActive, blocking,
                    lockReason, sendSize, sendBufferStuck && sendSize > 0, targetViews
            ));
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.inspectProvider", "Failed to inspect PatternProviderLogic", t);
            return Optional.empty();
        }
    }

    /**
     * 检查供应器槽位中对应样板是否仍可被 PatternDetailsHelper 解码。
     */
    public static boolean isPatternValidInLevel(IPatternDetails pattern, @Nullable Level level) {
        if (level == null || pattern == null) {
            return true;
        }
        try {
            AEItemKey def = pattern.getDefinition();
            if (def == null) {
                return false;
            }
            ItemStack stack = def.toStack();
            if (stack.isEmpty()) {
                return false;
            }
            return PatternDetailsHelper.decodePattern(stack, level) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 查询网络存储中某个 AEKey 的当前可用数量（只读，不修改网络库存）。
     */
    public static long getNetworkStoredAmount(IGrid grid, AEKey key) {
        try {
            MEStorage storage = grid.getStorageService().getInventory();
            KeyCounter cached = grid.getStorageService().getCachedInventory();
            if (cached != null) {
                return cached.get(key);
            }
            return storage != null ? storage.getAvailableStacks().get(key) : 0L;
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.readStorage", "Failed to query AE2 storage amount", t);
            return 0L;
        }
    }

    private static StuckContext.TargetView inspectTargetSide(
            ServerLevel level,
            BlockPos providerPos,
            Direction pushSide,
            @Nullable IActionSource actionSource,
            Set<AEKey> patternInputs,
            @Nullable IPatternDetails pattern
    ) {
        BlockPos adjPos = providerPos.relative(pushSide).immutable();
        ResourceLocation dim = level.dimension().location();
        boolean adjLoaded = level.isLoaded(adjPos);
        if (!adjLoaded) {
            return new StuckContext.TargetView(
                    dim, adjPos, pushSide, adjPos.toShortString(),
                    false, false, false, false, false, false, 0, 0
            );
        }

        BlockEntity adjBe = level.getBlockEntity(adjPos);
        String targetLabel = level.getBlockState(adjPos).getBlock().getName().getString();
        Direction adjFace = pushSide.getOpposite();

        // 1. 优先检查 ICraftingMachine（如分子装配室）
        ICraftingMachine craftingMachine = ICraftingMachine.of(level, adjPos, adjFace);
        boolean isCraftingMachine = craftingMachine != null && craftingMachine.acceptsPlans();

        // 2. 检查 PatternProviderTarget（只读 + SIMULATE）
        PatternProviderTarget target = null;
        if (actionSource != null) {
            target = PatternProviderTarget.get(level, adjPos, adjBe, adjFace, actionSource);
        }
        boolean hasTarget = isCraftingMachine || target != null;

        boolean containsInput = false;
        boolean acceptsAllSimulated = true;
        if (target != null) {
            if (patternInputs != null && !patternInputs.isEmpty()) {
                try {
                    containsInput = target.containsPatternInput(patternInputs);
                } catch (Throwable ignored) {
                    containsInput = false;
                }
            }
            if (pattern != null && pattern.supportsPushInputsToExternalInventory()) {
                acceptsAllSimulated = simulatePatternInputs(target, pattern);
            }
        } else if (!isCraftingMachine) {
            acceptsAllSimulated = false;
        }

        // 3. 启发式检查目标能量能力（用于 MACHINE_IDLE 规则）
        boolean hasEnergy = false;
        int energyStored = 0;
        int maxEnergy = 0;
        IEnergyStorage energy = level.getCapability(Capabilities.EnergyStorage.BLOCK, adjPos, adjFace);
        if (energy == null) {
            energy = level.getCapability(Capabilities.EnergyStorage.BLOCK, adjPos, null);
        }
        if (energy != null && energy.getMaxEnergyStored() > 0) {
            hasEnergy = true;
            energyStored = energy.getEnergyStored();
            maxEnergy = energy.getMaxEnergyStored();
        }

        return new StuckContext.TargetView(
                dim, adjPos, pushSide, targetLabel,
                true, hasTarget, isCraftingMachine, acceptsAllSimulated,
                containsInput, hasEnergy, energyStored, maxEnergy
        );
    }

    /**
     * 严格使用 Actionable.SIMULATE 模拟插入样板的每项输入，绝不真实插入物品/流体。
     */
    private static boolean simulatePatternInputs(PatternProviderTarget target, IPatternDetails pattern) {
        try {
            IPatternDetails.IInput[] inputs = pattern.getInputs();
            if (inputs == null || inputs.length == 0) {
                return true;
            }
            for (IPatternDetails.IInput input : inputs) {
                if (input == null) {
                    continue;
                }
                GenericStack[] possible = input.getPossibleInputs();
                if (possible == null || possible.length == 0) {
                    continue;
                }
                long mult = Math.max(1L, input.getMultiplier());
                boolean anyAccepted = false;
                for (GenericStack candidate : possible) {
                    if (candidate == null || candidate.what() == null) {
                        continue;
                    }
                    long needed = Math.max(1L, candidate.amount() * mult);
                    long accepted = target.insert(candidate.what(), needed, Actionable.SIMULATE);
                    if (accepted >= needed) {
                        anyAccepted = true;
                        break;
                    }
                }
                if (!anyAccepted) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.simulateInsert", "Failed to simulate pattern insert", t);
            return true;
        }
    }

    /**
     * 复现 PatternProviderLogic#getActiveSides（docs/API_NOTES.md §10），排除相邻同网供应器与接口。
     */
    private static Set<Direction> computeActiveSides(PatternProviderLogicHost host, @Nullable IGridNode node) {
        EnumSet<Direction> raw = host.getTargets();
        EnumSet<Direction> sides = raw != null ? EnumSet.copyOf(raw) : EnumSet.noneOf(Direction.class);
        if (node != null) {
            IGrid ownGrid = Ae2GridAccess.getGridSafely(node);
            for (Map.Entry<Direction, IGridConnection> entry : node.getInWorldConnections().entrySet()) {
                IGridNode other = entry.getValue().getOtherSide(node);
                if (other == null) {
                    continue;
                }
                Object owner = other.getOwner();
                if (owner instanceof PatternProviderLogicHost) {
                    sides.remove(entry.getKey());
                } else if (owner instanceof InterfaceLogicHost
                        && ownGrid != null
                        && ownGrid.equals(Ae2GridAccess.getGridSafely(other))) {
                    sides.remove(entry.getKey());
                }
            }
        }
        return sides;
    }

    private static String resolveProviderLabel(PatternProviderLogicHost host, @Nullable IGridNode node, BlockPos pos) {
        if (node != null) {
            Optional<net.minecraft.network.chat.Component> custom = Ae2GridAccess.getNodeCustomName(node);
            if (custom.isPresent() && !custom.get().getString().isBlank()) {
                return custom.get().getString();
            }
        }
        try {
            if (host.getTerminalGroup() != null && host.getTerminalGroup().name() != null) {
                String name = host.getTerminalGroup().name().getString();
                if (!name.isBlank()) {
                    return name;
                }
            }
        } catch (Throwable ignored) {
            // fallback below
        }
        return "Pattern Provider (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ")";
    }

    // ---- Accessor + 缓存反射回退辅助方法 ----

    @Nullable
    private static ExecutingCraftingJob readJob(CraftingCpuLogic logic) {
        if (logic instanceof CraftingCpuLogicAccessor acc) {
            return acc.ae2toolkit$getJob();
        }
        ensureJobFields();
        try {
            return cpuLogicJobField != null ? (ExecutingCraftingJob) cpuLogicJobField.get(logic) : null;
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.reflect.job", "Failed to read CraftingCpuLogic#job", t);
            return null;
        }
    }

    @Nullable
    private static ListCraftingInventory readJobWaitingFor(ExecutingCraftingJob job) {
        if (job instanceof ExecutingCraftingJobAccessor acc) {
            return acc.ae2toolkit$getWaitingFor();
        }
        ensureJobFields();
        try {
            return jobWaitingForField != null ? (ListCraftingInventory) jobWaitingForField.get(job) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static Map<IPatternDetails, ?> readJobTasks(ExecutingCraftingJob job) {
        if (job instanceof ExecutingCraftingJobAccessor acc) {
            return acc.ae2toolkit$getTasks();
        }
        ensureJobFields();
        try {
            return jobTasksField != null ? (Map<IPatternDetails, ?>) jobTasksField.get(job) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static long readJobRemaining(ExecutingCraftingJob job) {
        if (job instanceof ExecutingCraftingJobAccessor acc) {
            return acc.ae2toolkit$getRemainingAmount();
        }
        ensureJobFields();
        try {
            return jobRemainingField != null ? jobRemainingField.getLong(job) : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Nullable
    private static Integer readJobPlayerId(ExecutingCraftingJob job) {
        if (job instanceof ExecutingCraftingJobAccessor acc) {
            return acc.ae2toolkit$getPlayerId();
        }
        ensureJobFields();
        try {
            return jobPlayerIdField != null ? (Integer) jobPlayerIdField.get(job) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean readJobSuspended(ExecutingCraftingJob job) {
        if (job instanceof ExecutingCraftingJobAccessor acc) {
            return acc.ae2toolkit$isSuspended();
        }
        ensureJobFields();
        try {
            return jobSuspendedField != null && jobSuspendedField.getBoolean(job);
        } catch (Throwable t) {
            return false;
        }
    }

    private static long readTaskProgressValue(@Nullable Object taskProgress) {
        if (taskProgress == null) {
            return 0L;
        }
        if (!taskProgressFieldResolved) {
            try {
                Field f = taskProgress.getClass().getDeclaredField("value");
                f.setAccessible(true);
                taskProgressValueField = f;
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("craft.reflect.taskProgress", "Failed to locate TaskProgress#value", t);
            } finally {
                taskProgressFieldResolved = true;
            }
        }
        Field f = taskProgressValueField;
        if (f == null) {
            return 0L;
        }
        try {
            return f.getLong(taskProgress);
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Nullable
    private static PatternProviderLogicHost readProviderHost(PatternProviderLogic logic) {
        if (logic instanceof PatternProviderLogicAccessor acc) {
            return acc.ae2toolkit$getHost();
        }
        ensureProviderFields();
        try {
            return ppHostField != null ? (PatternProviderLogicHost) ppHostField.get(logic) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static IManagedGridNode readProviderMainNode(PatternProviderLogic logic) {
        if (logic instanceof PatternProviderLogicAccessor acc) {
            return acc.ae2toolkit$getMainNode();
        }
        ensureProviderFields();
        try {
            return ppMainNodeField != null ? (IManagedGridNode) ppMainNodeField.get(logic) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static IActionSource readProviderActionSource(PatternProviderLogic logic) {
        if (logic instanceof PatternProviderLogicAccessor acc) {
            return acc.ae2toolkit$getActionSource();
        }
        ensureProviderFields();
        try {
            return ppActionSourceField != null ? (IActionSource) ppActionSourceField.get(logic) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<AEKey> readProviderPatternInputs(PatternProviderLogic logic) {
        if (logic instanceof PatternProviderLogicAccessor acc) {
            return acc.ae2toolkit$getPatternInputs();
        }
        ensureProviderFields();
        try {
            Set<AEKey> s = ppPatternInputsField != null ? (Set<AEKey>) ppPatternInputsField.get(logic) : null;
            return s != null ? s : Collections.emptySet();
        } catch (Throwable t) {
            return Collections.emptySet();
        }
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static List<GenericStack> readProviderSendList(PatternProviderLogic logic) {
        if (logic instanceof PatternProviderLogicAccessor acc) {
            return acc.ae2toolkit$getSendList();
        }
        ensureProviderFields();
        try {
            return ppSendListField != null ? (List<GenericStack>) ppSendListField.get(logic) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void ensureJobFields() {
        if (jobFieldsResolved) {
            return;
        }
        try {
            cpuLogicJobField = CraftingCpuLogic.class.getDeclaredField("job");
            cpuLogicJobField.setAccessible(true);
            jobWaitingForField = ExecutingCraftingJob.class.getDeclaredField("waitingFor");
            jobWaitingForField.setAccessible(true);
            jobTasksField = ExecutingCraftingJob.class.getDeclaredField("tasks");
            jobTasksField.setAccessible(true);
            jobRemainingField = ExecutingCraftingJob.class.getDeclaredField("remainingAmount");
            jobRemainingField.setAccessible(true);
            jobPlayerIdField = ExecutingCraftingJob.class.getDeclaredField("playerId");
            jobPlayerIdField.setAccessible(true);
            jobSuspendedField = ExecutingCraftingJob.class.getDeclaredField("suspended");
            jobSuspendedField.setAccessible(true);
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.reflect.jobFields", "Failed to cache ExecutingCraftingJob fields", t);
        } finally {
            jobFieldsResolved = true;
        }
    }

    private static void ensureProviderFields() {
        if (ppFieldsResolved) {
            return;
        }
        try {
            ppHostField = PatternProviderLogic.class.getDeclaredField("host");
            ppHostField.setAccessible(true);
            ppMainNodeField = PatternProviderLogic.class.getDeclaredField("mainNode");
            ppMainNodeField.setAccessible(true);
            ppActionSourceField = PatternProviderLogic.class.getDeclaredField("actionSource");
            ppActionSourceField.setAccessible(true);
            ppPatternInputsField = PatternProviderLogic.class.getDeclaredField("patternInputs");
            ppPatternInputsField.setAccessible(true);
            ppSendListField = PatternProviderLogic.class.getDeclaredField("sendList");
            ppSendListField.setAccessible(true);
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("craft.reflect.providerFields", "Failed to cache PatternProviderLogic fields", t);
        } finally {
            ppFieldsResolved = true;
        }
    }
}
