package com.ae2toolkit.module.craft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ae2toolkit.module.craft.StuckContext.PendingPatternView;
import com.ae2toolkit.module.craft.StuckContext.ProviderView;
import com.ae2toolkit.module.craft.StuckContext.StackView;
import com.ae2toolkit.module.craft.StuckContext.TargetView;
import com.ae2toolkit.module.craft.StuckContext.WaitingItemView;
import com.ae2toolkit.module.craft.rules.BlockingLockedRule;
import com.ae2toolkit.module.craft.rules.ChunkUnloadedRule;
import com.ae2toolkit.module.craft.rules.MachineIdleRule;
import com.ae2toolkit.module.craft.rules.MissingIngredientRule;
import com.ae2toolkit.module.craft.rules.NoReturnRule;
import com.ae2toolkit.module.craft.rules.NoTargetRule;
import com.ae2toolkit.module.craft.rules.PatternInvalidRule;
import com.ae2toolkit.module.craft.rules.ProviderOfflineRule;
import com.ae2toolkit.module.craft.rules.SendBufferStuckRule;
import com.ae2toolkit.module.craft.rules.TargetFullRule;
import com.ae2toolkit.module.craft.rules.UnknownFallbackRule;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class StuckRulesTest {

    private static final ResourceLocation OVERWORLD =
            ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static TargetView target(
            BlockPos pos,
            boolean chunkLoaded,
            boolean hasTarget,
            boolean isCraftingMachine,
            boolean acceptsAllInputsSimulated,
            boolean containsPatternInput,
            boolean hasEnergyCapability,
            int energyStored,
            int maxEnergyStored
    ) {
        return new TargetView(
                OVERWORLD,
                pos,
                Direction.NORTH,
                "Electric Furnace",
                chunkLoaded,
                hasTarget,
                isCraftingMachine,
                acceptsAllInputsSimulated,
                containsPatternInput,
                hasEnergyCapability,
                energyStored,
                maxEnergyStored
        );
    }

    private static ProviderView provider(
            BlockPos pos,
            boolean chunkLoaded,
            boolean nodeActive,
            boolean blockingMode,
            String lockReason,
            int sendBufferSize,
            boolean sendBufferStuck,
            List<TargetView> targets
    ) {
        return new ProviderView(
                OVERWORLD,
                pos,
                null,
                "Pattern Provider",
                chunkLoaded,
                nodeActive,
                blockingMode,
                lockReason,
                sendBufferSize,
                sendBufferStuck,
                targets
        );
    }

    private static PendingPatternView pattern(
            boolean valid,
            String invalidReason,
            boolean supportsExternalPush,
            List<ProviderView> providers
    ) {
        return new PendingPatternView(
                "Silicon x1",
                List.of(new StackView("ae2:certus_quartz_dust", "Certus Quartz Dust", 1)),
                List.of(new StackView("ae2:silicon", "Silicon", 1)),
                4L,
                valid,
                invalidReason,
                supportsExternalPush,
                providers
        );
    }

    private static StuckContext context(
            int stuckSeconds,
            int thresholdSeconds,
            List<PendingPatternView> pendingPatterns,
            List<WaitingItemView> waitingItems
    ) {
        return new StuckContext(
                1,
                "cpu-0",
                "Main CPU",
                "Printed Silicon x4",
                10L,
                6L,
                4L,
                stuckSeconds,
                thresholdSeconds,
                false,
                false,
                false,
                "",
                pendingPatterns,
                waitingItems,
                "cpu=Main CPU, waiting=4"
        );
    }

    // ---- 1. ChunkUnloadedRule ----

    @Test
    void chunkUnloadedRule_hitsForUnloadedProviderAndTarget_andSkipsWhenLoaded() {
        ChunkUnloadedRule rule = new ChunkUnloadedRule();
        BlockPos providerPos = new BlockPos(10, 64, 10);
        BlockPos targetPos = new BlockPos(10, 64, 9);

        // Unloaded provider
        StuckContext unloadedProviderCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, false, false, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        Optional<Finding> hit1 = rule.check(unloadedProviderCtx);
        assertTrue(hit1.isPresent());
        assertEquals(StuckReason.CHUNK_UNLOADED, hit1.get().reason());
        assertEquals(Severity.CRITICAL, hit1.get().severity());
        assertEquals(1, hit1.get().targets().size());
        assertEquals(providerPos, hit1.get().targets().get(0).pos());

        // Loaded provider + unloaded target -> should link provider -> target
        StuckContext unloadedTargetCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, false, false, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit2 = rule.check(unloadedTargetCtx);
        assertTrue(hit2.isPresent());
        assertEquals(providerPos, hit2.get().targets().get(0).pos());
        assertEquals(targetPos, hit2.get().targets().get(0).linkToPos());

        // Negative: all loaded
        StuckContext loadedCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(loadedCtx).isEmpty());
    }

    // ---- 2. ProviderOfflineRule ----

    @Test
    void providerOfflineRule_hitsForLoadedOfflineProvider_andSkipsUnloadedOrActive() {
        ProviderOfflineRule rule = new ProviderOfflineRule();
        BlockPos providerPos = new BlockPos(12, 64, 10);

        StuckContext offlineCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, false, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        Optional<Finding> hit = rule.check(offlineCtx);
        assertTrue(hit.isPresent());
        assertEquals(StuckReason.PROVIDER_OFFLINE, hit.get().reason());
        assertEquals(Severity.CRITICAL, hit.get().severity());
        assertEquals(providerPos, hit.get().targets().get(0).pos());

        // Negative: unloaded offline provider should be handled by ChunkUnloadedRule, not ProviderOfflineRule
        StuckContext unloadedCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, false, false, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(unloadedCtx).isEmpty());

        // Negative: loaded active provider
        StuckContext activeCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(activeCtx).isEmpty());
    }

    // ---- 3. PatternInvalidRule ----

    @Test
    void patternInvalidRule_hitsForInvalidPattern_andSkipsValid() {
        PatternInvalidRule rule = new PatternInvalidRule();
        BlockPos providerPos = new BlockPos(20, 64, 20);

        StuckContext invalidCtx = context(20, 15, List.of(
                pattern(false, "Missing recipe outputs", true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        Optional<Finding> hit = rule.check(invalidCtx);
        assertTrue(hit.isPresent());
        assertEquals(StuckReason.PATTERN_INVALID, hit.get().reason());
        assertEquals(Severity.CRITICAL, hit.get().severity());
        assertEquals("Missing recipe outputs", hit.get().evidence().get("invalidReason"));
        assertEquals(providerPos, hit.get().targets().get(0).pos());

        // Negative: valid pattern
        StuckContext validCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(validCtx).isEmpty());
    }

    // ---- 4. SendBufferStuckRule ----

    @Test
    void sendBufferStuckRule_hitsWhenStuckOrBufferedPastThreshold_andSkipsOtherwise() {
        SendBufferStuckRule rule = new SendBufferStuckRule();
        BlockPos providerPos = new BlockPos(30, 64, 30);
        BlockPos targetPos = new BlockPos(30, 64, 29);

        // Explicitly flagged sendBufferStuck
        StuckContext flaggedCtx = context(5, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 3, true, List.of(
                                target(targetPos, true, true, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit1 = rule.check(flaggedCtx);
        assertTrue(hit1.isPresent());
        assertEquals(StuckReason.SEND_BUFFER_STUCK, hit1.get().reason());
        assertEquals(Severity.HIGH, hit1.get().severity());
        assertEquals("3", hit1.get().evidence().get("sendBufferSize"));
        assertEquals(targetPos, hit1.get().targets().get(0).linkToPos());

        // Non-empty buffer past threshold
        StuckContext thresholdCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 2, false, List.of(
                                target(targetPos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(thresholdCtx).isPresent());

        // Negative: non-empty buffer below threshold & not flagged
        StuckContext belowThresholdCtx = context(5, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 2, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(belowThresholdCtx).isEmpty());

        // Negative: empty buffer
        StuckContext emptyBufferCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(emptyBufferCtx).isEmpty());
    }

    // ---- 5. BlockingLockedRule ----

    @Test
    void blockingLockedRule_hitsForBlockingWithInputOrLockReason_andSkipsOtherwise() {
        BlockingLockedRule rule = new BlockingLockedRule();
        BlockPos providerPos = new BlockPos(40, 64, 40);
        BlockPos targetPos = new BlockPos(40, 64, 39);

        // Blocking mode + target contains pattern input
        StuckContext blockingCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, true, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, true, false, 0, 0)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit1 = rule.check(blockingCtx);
        assertTrue(hit1.isPresent());
        assertEquals(StuckReason.BLOCKING_LOCKED, hit1.get().reason());
        assertEquals(Severity.HIGH, hit1.get().severity());
        assertEquals(targetPos, hit1.get().targets().get(0).linkToPos());

        // Lock crafting mode (e.g. waiting for redstone/result)
        StuckContext lockReasonCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "LOCK_UNTIL_RESULT", 0, false, List.of(
                                target(targetPos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit2 = rule.check(lockReasonCtx);
        assertTrue(hit2.isPresent());
        assertEquals("LOCK_UNTIL_RESULT", hit2.get().evidence().get("lockReason"));
        assertEquals(targetPos, hit2.get().targets().get(0).linkToPos());

        // Negative: blocking mode on, but target does NOT contain pattern input and lockReason is NONE
        StuckContext clearCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, true, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(clearCtx).isEmpty());
    }

    // ---- 6. NoTargetRule ----

    @Test
    void noTargetRule_hitsWhenNoAdjacentTarget_andSkipsNonExternalOrHasTargetOrUnloaded() {
        NoTargetRule rule = new NoTargetRule();
        BlockPos providerPos = new BlockPos(50, 64, 50);
        BlockPos airPos = new BlockPos(50, 64, 49);

        // Empty target list
        StuckContext emptyTargetsCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        Optional<Finding> hit1 = rule.check(emptyTargetsCtx);
        assertTrue(hit1.isPresent());
        assertEquals(StuckReason.NO_TARGET, hit1.get().reason());
        assertEquals(Severity.HIGH, hit1.get().severity());
        assertEquals(providerPos, hit1.get().targets().get(0).pos());

        // Loaded sides all have !hasTarget
        StuckContext allEmptySidesCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(airPos, true, false, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(allEmptySidesCtx).isPresent());

        // Negative: supportsExternalPush == false
        StuckContext nonExternalCtx = context(20, 15, List.of(
                pattern(true, null, false, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of())
                ))
        ), List.of());
        assertTrue(rule.check(nonExternalCtx).isEmpty());

        // Negative: has a valid target
        StuckContext hasTargetCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(airPos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(hasTargetCtx).isEmpty());

        // Negative: target side is unloaded (avoid false positive when ChunkUnloadedRule applies)
        StuckContext unloadedSideCtx = context(20, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(airPos, false, false, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(unloadedSideCtx).isEmpty());
    }

    // ---- 7. TargetFullRule ----

    @Test
    void targetFullRule_hitsOnlyWhenAllAvailableNonCraftingTargetsRejectInsert() {
        TargetFullRule rule = new TargetFullRule();
        BlockPos providerPos = new BlockPos(60, 64, 60);
        BlockPos fullPos = new BlockPos(60, 64, 59);
        BlockPos freePos = new BlockPos(60, 64, 61);

        // Single target rejects simulated insert -> HIT
        StuckContext fullCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(fullPos, true, true, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit = rule.check(fullCtx);
        assertTrue(hit.isPresent());
        assertEquals(StuckReason.TARGET_FULL, hit.get().reason());
        assertEquals(Severity.HIGH, hit.get().severity());
        assertEquals(1, hit.get().targets().size());
        assertEquals(LocateTarget.COLOR_PROVIDER, hit.get().targets().get(0).colorArgb());
        assertEquals(fullPos, hit.get().targets().get(0).linkToPos());

        // Negative: 2 targets, 1 full and 1 accepts -> NO false positive
        StuckContext partialFullCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(fullPos, true, true, false, false, false, false, 0, 0),
                                target(freePos, true, true, false, true, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(partialFullCtx).isEmpty());

        // Negative: crafting machine target available -> NO false positive
        StuckContext craftingMachineCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(fullPos, true, true, false, false, false, false, 0, 0),
                                target(freePos, true, true, true, false, false, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(craftingMachineCtx).isEmpty());
    }

    // ---- 8. MissingIngredientRule ----

    @Test
    void missingIngredientRule_hitsForTrulyMissingWaitingItem_andSkipsCraftableOrPendingOrStored() {
        MissingIngredientRule rule = new MissingIngredientRule();

        StuckContext missingCtx = context(20, 15, List.of(), List.of(
                new WaitingItemView("minecraft:redstone", "Redstone", 16, 0, false, false)
        ));
        Optional<Finding> hit = rule.check(missingCtx);
        assertTrue(hit.isPresent());
        assertEquals(StuckReason.MISSING_INGREDIENT, hit.get().reason());
        assertEquals(Severity.HIGH, hit.get().severity());
        assertTrue(hit.get().evidence().get("item").contains("Redstone x16"));

        // Negative: stored in network
        assertTrue(rule.check(context(20, 15, List.of(), List.of(
                new WaitingItemView("minecraft:redstone", "Redstone", 16, 10, false, false)
        ))).isEmpty());

        // Negative: has craftable pattern
        assertTrue(rule.check(context(20, 15, List.of(), List.of(
                new WaitingItemView("minecraft:redstone", "Redstone", 16, 0, true, false)
        ))).isEmpty());

        // Negative: has pending task
        assertTrue(rule.check(context(20, 15, List.of(), List.of(
                new WaitingItemView("minecraft:redstone", "Redstone", 16, 0, false, true)
        ))).isEmpty());
    }

    // ---- 9. NoReturnRule ----

    @Test
    void noReturnRule_hitsForMachineConsumedOrAllDispatched_andSkipsBelowThresholdOrMissingOnly() {
        NoReturnRule rule = new NoReturnRule();
        BlockPos providerPos = new BlockPos(70, 64, 70);
        BlockPos targetPos = new BlockPos(70, 64, 69);

        // Case A: pushed to machine, machine ate inputs, no output returned, energy present in evidence
        StuckContext caseACtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, false, true, 5000, 10000)
                        ))
                ))
        ), List.of(
                new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)
        ));
        Optional<Finding> hitA = rule.check(caseACtx);
        assertTrue(hitA.isPresent());
        assertEquals(StuckReason.NO_RETURN, hitA.get().reason());
        assertEquals(Severity.MEDIUM, hitA.get().severity());
        assertEquals("5000 / 10000 FE", hitA.get().evidence().get("energy"));
        assertEquals(targetPos, hitA.get().targets().get(0).linkToPos());

        // Case B: all patterns already dispatched (pendingPatterns empty), waiting on output (not missing)
        StuckContext caseBCtx = context(30, 15, List.of(), List.of(
                new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)
        ));
        Optional<Finding> hitB = rule.check(caseBCtx);
        assertTrue(hitB.isPresent());
        assertEquals(StuckReason.NO_RETURN, hitB.get().reason());
        assertEquals("all_patterns_dispatched", hitB.get().evidence().get("mode"));

        // Negative: below stuck threshold
        StuckContext belowThresholdCtx = context(10, 15, List.of(), List.of(
                new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)
        ));
        assertTrue(rule.check(belowThresholdCtx).isEmpty());

        // Negative: Case B when waiting item is strictly a MissingIngredient
        StuckContext missingOnlyCtx = context(30, 15, List.of(), List.of(
                new WaitingItemView("minecraft:redstone", "Redstone", 4, 0, false, false)
        ));
        assertTrue(rule.check(missingOnlyCtx).isEmpty());
    }

    // ---- 10. MachineIdleRule ----

    @Test
    void machineIdleRule_hitsForZeroEnergyTarget_andSkipsPoweredOrNoEnergyCap() {
        MachineIdleRule rule = new MachineIdleRule();
        BlockPos providerPos = new BlockPos(80, 64, 80);
        BlockPos targetPos = new BlockPos(80, 64, 79);

        StuckContext idleCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, true, true, 0, 50000)
                        ))
                ))
        ), List.of());
        Optional<Finding> hit = rule.check(idleCtx);
        assertTrue(hit.isPresent());
        assertEquals(StuckReason.MACHINE_IDLE, hit.get().reason());
        assertEquals(Severity.MEDIUM, hit.get().severity());
        assertEquals("0 / 50000 FE", hit.get().evidence().get("energy"));
        assertEquals(targetPos, hit.get().targets().get(0).linkToPos());

        // Negative: powered machine
        StuckContext poweredCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, true, true, 1200, 50000)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(poweredCtx).isEmpty());

        // Negative: no energy capability (e.g., chest or vanilla furnace)
        StuckContext noCapCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(providerPos, true, true, false, "NONE", 0, false, List.of(
                                target(targetPos, true, true, false, true, true, false, 0, 0)
                        ))
                ))
        ), List.of());
        assertTrue(rule.check(noCapCtx).isEmpty());
    }

    // ---- 11. UnknownFallbackRule ----

    @Test
    void unknownFallbackRule_alwaysReturnsUnknownFindingWithDebugEvidence() {
        UnknownFallbackRule rule = new UnknownFallbackRule();
        StuckContext ctx = context(45, 15, List.of(), List.of());

        Optional<Finding> hit = rule.check(ctx);
        assertTrue(hit.isPresent());
        Finding finding = hit.get();
        assertEquals(StuckReason.UNKNOWN, finding.reason());
        assertEquals(Severity.INFO, finding.severity());
        assertEquals("Main CPU", finding.evidence().get("cpu"));
        assertEquals("Printed Silicon x4", finding.evidence().get("output"));
        assertEquals("45s", finding.evidence().get("stuckSeconds"));
        assertEquals("6 / 10", finding.evidence().get("progress"));
        assertEquals("false", finding.evidence().get("suspended"));
        assertEquals("false", finding.evidence().get("cantStoreItems"));
        assertEquals("false", finding.evidence().get("degraded"));
        assertEquals("cpu=Main CPU, waiting=4", finding.evidence().get("raw"));
    }

    // ---- 4 Key Acceptance Scenarios via StuckAnalyzer.getInstance() ----

    @Test
    void acceptanceScenarios_returnExpectedPrimaryFindingFirst() {
        StuckAnalyzer analyzer = StuckAnalyzer.getInstance();
        BlockPos pPos = new BlockPos(100, 64, 100);
        BlockPos tPos = new BlockPos(100, 64, 99);

        // Scenario 1: TARGET_FULL
        StuckContext targetFullCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(pPos, true, true, false, "NONE", 0, false, List.of(
                                target(tPos, true, true, false, false, false, true, 4000, 10000)
                        ))
                ))
        ), List.of(new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)));
        List<Finding> targetFullFindings = analyzer.analyze(targetFullCtx);
        assertFalse(targetFullFindings.isEmpty());
        assertEquals(StuckReason.TARGET_FULL, targetFullFindings.get(0).reason());

        // Scenario 2: BLOCKING_LOCKED (prioritized even if target also rejects simulated insert)
        StuckContext blockingCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(pPos, true, true, true, "NONE", 0, false, List.of(
                                target(tPos, true, true, false, false, true, true, 4000, 10000)
                        ))
                ))
        ), List.of(new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)));
        List<Finding> blockingFindings = analyzer.analyze(blockingCtx);
        assertFalse(blockingFindings.isEmpty());
        assertEquals(StuckReason.BLOCKING_LOCKED, blockingFindings.get(0).reason());

        // Scenario 3: NO_RETURN
        StuckContext noReturnCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(pPos, true, true, false, "NONE", 0, false, List.of(
                                target(tPos, true, true, false, true, false, true, 4000, 10000)
                        ))
                ))
        ), List.of(new WaitingItemView("ae2:silicon", "Silicon", 4, 0, true, true)));
        List<Finding> noReturnFindings = analyzer.analyze(noReturnCtx);
        assertFalse(noReturnFindings.isEmpty());
        assertEquals(StuckReason.NO_RETURN, noReturnFindings.get(0).reason());

        // Scenario 4: CHUNK_UNLOADED (CRITICAL always ranks ahead of HIGH/MEDIUM)
        StuckContext chunkUnloadedCtx = context(30, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(pPos, true, true, false, "NONE", 0, false, List.of(
                                target(tPos, false, false, false, false, false, false, 0, 0)
                        ))
                ))
        ), List.of(new WaitingItemView("minecraft:redstone", "Redstone", 4, 0, false, false)));
        List<Finding> unloadedFindings = analyzer.analyze(chunkUnloadedCtx);
        assertFalse(unloadedFindings.isEmpty());
        assertEquals(StuckReason.CHUNK_UNLOADED, unloadedFindings.get(0).reason());
        assertEquals(Severity.CRITICAL, unloadedFindings.get(0).severity());
    }

    // ---- Analyzer Fallback, Configurable Order, and SlicedAnalysis ----

    @Test
    void analyzer_usesFallbackOnlyWhenNoPrimaryRuleHits() {
        StuckAnalyzer analyzer = StuckAnalyzer.getInstance();

        // No primary rule matches -> UNKNOWN fallback
        StuckContext unknownCtx = context(10, 15, List.of(), List.of());
        List<Finding> fallbackFindings = analyzer.analyze(unknownCtx);
        assertEquals(1, fallbackFindings.size());
        assertEquals(StuckReason.UNKNOWN, fallbackFindings.get(0).reason());

        // Primary rule matches -> UNKNOWN fallback must NOT be included
        StuckContext missingCtx = context(20, 15, List.of(), List.of(
                new WaitingItemView("minecraft:diamond", "Diamond", 2, 0, false, false)
        ));
        List<Finding> primaryFindings = analyzer.analyze(missingCtx);
        assertEquals(1, primaryFindings.size());
        assertEquals(StuckReason.MISSING_INGREDIENT, primaryFindings.get(0).reason());
    }

    @Test
    void analyzer_setRuleOrderReordersTieBreakForEqualSeverity() {
        StuckAnalyzer custom = new StuckAnalyzer(List.of(
                new BlockingLockedRule(),
                new TargetFullRule(),
                new UnknownFallbackRule()
        ));
        BlockPos pPos = new BlockPos(1, 64, 1);
        BlockPos tPos = new BlockPos(1, 64, 2);

        // Both BlockingLockedRule (HIGH) and TargetFullRule (HIGH) hit
        StuckContext bothHitCtx = context(25, 15, List.of(
                pattern(true, null, true, List.of(
                        provider(pPos, true, true, true, "NONE", 0, false, List.of(
                                target(tPos, true, true, false, false, true, false, 0, 0)
                        ))
                ))
        ), List.of());

        List<Finding> initial = custom.analyze(bothHitCtx);
        assertEquals(2, initial.size());
        assertEquals(StuckReason.BLOCKING_LOCKED, initial.get(0).reason());
        assertEquals(StuckReason.TARGET_FULL, initial.get(1).reason());

        custom.setRuleOrder(List.of("TargetFullRule", "BlockingLockedRule"));
        assertEquals("TargetFullRule", custom.getRules().get(0).id());

        List<Finding> reordered = custom.analyze(bothHitCtx);
        assertEquals(2, reordered.size());
        assertEquals(StuckReason.TARGET_FULL, reordered.get(0).reason());
        assertEquals(StuckReason.BLOCKING_LOCKED, reordered.get(1).reason());
    }

    @Test
    void slicedAnalysis_completesAcrossMultipleStepsAndMatchesAnalyze() {
        StuckAnalyzer analyzer = StuckAnalyzer.getInstance();
        BlockPos pPos = new BlockPos(5, 64, 5);
        BlockPos tPos = new BlockPos(5, 64, 6);

        // Case 1: Multiple primary rules hit (CRITICAL + HIGH + MEDIUM)
        StuckContext multiHitCtx = context(30, 15, List.of(
                pattern(false, "Broken NBT", true, List.of(
                        provider(pPos, true, true, true, "NONE", 0, false, List.of(
                                target(tPos, true, true, false, false, true, true, 0, 10000)
                        ))
                ))
        ), List.of(new WaitingItemView("minecraft:iron_ingot", "Iron Ingot", 8, 0, false, false)));

        List<Finding> syncResult = analyzer.analyze(multiHitCtx);
        StuckAnalyzer.SlicedAnalysis sliced = analyzer.startSlicedAnalysis(multiHitCtx);
        assertFalse(sliced.isDone());

        int steps = 0;
        while (sliced.step(0L)) {
            steps++;
            assertFalse(sliced.isDone());
        }
        steps++; // final step that returned false
        assertTrue(sliced.isDone());
        assertTrue(steps > 1, "Zero-budget slicing should span multiple steps");
        assertEquals(syncResult, sliced.getResult());
        assertNotNull(sliced.getResult());
        assertEquals(StuckReason.PATTERN_INVALID, sliced.getResult().get(0).reason());

        // Case 2: No primary rule hits -> fallback executes in sliced mode and matches sync
        StuckContext fallbackCtx = context(5, 15, List.of(), List.of());
        List<Finding> syncFallback = analyzer.analyze(fallbackCtx);
        StuckAnalyzer.SlicedAnalysis slicedFallback = analyzer.startSlicedAnalysis(fallbackCtx);
        int fallbackSteps = 0;
        while (slicedFallback.step(0L)) {
            fallbackSteps++;
        }
        fallbackSteps++;
        assertTrue(slicedFallback.isDone());
        assertTrue(fallbackSteps > 1);
        assertEquals(syncFallback, slicedFallback.getResult());
    }
}
