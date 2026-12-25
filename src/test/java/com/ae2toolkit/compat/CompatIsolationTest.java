package com.ae2toolkit.compat;

import appeng.api.config.CpuSelectionMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.CraftingJobStatus;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.KeyCounter;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ae2toolkit.compat.ae2wtlib.Ae2WtLibCompat;
import com.ae2toolkit.compat.extendedae.ExtendedAeCompat;
import com.ae2toolkit.compat.neoecoae.NeoEcoCraftCpuAdapter;
import com.ae2toolkit.mixin.compat.CompatMixinPlugin;
import com.ae2toolkit.module.craft.CraftCpuAdapter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 可选模组兼容隔离测试（在未加载任何可选附属模组的 JUnit 运行时环境下验证零 NoClassDefFoundError 与优雅降级）。
 */
class CompatIsolationTest {

    @Test
    void compatBootstrapIsSafeWithoutOptionalMods() {
        CompatBootstrap.init(null);
        Set<String> active = CompatBootstrap.getActiveCompatMods();
        assertNotNull(active);
        assertTrue(active.isEmpty(), "No optional compat mods should be active without NeoForge ModList");
        assertFalse(CompatBootstrap.isCompatActive(CompatBootstrap.MOD_EXTENDED_AE));
        assertFalse(CompatBootstrap.isCompatActive(CompatBootstrap.MOD_NEO_ECO_AE));
        assertFalse(CompatBootstrap.isCompatActive(CompatBootstrap.MOD_JADE));
        assertFalse(CompatBootstrap.isCompatActive(CompatBootstrap.MOD_AE2_WTLIB));
        assertTrue(CompatBootstrap.inspectOptionalProvider(null).isEmpty());
        assertTrue(CompatBootstrap.inspectOptionalProvider(new DummyCraftingProvider()).isEmpty());
    }

    @Test
    void compatMixinJsonIsValidAndOptional() throws Exception {
        try (InputStream is = CompatIsolationTest.class.getResourceAsStream("/mixins.ae2toolkit.compat.json")) {
            assertNotNull(is, "Missing /mixins.ae2toolkit.compat.json");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8))
                    .getAsJsonObject();

            assertFalse(root.get("required").getAsBoolean(), "Compat mixin config must have required=false");
            assertEquals("com.ae2toolkit.mixin.compat", root.get("package").getAsString());
            assertEquals("com.ae2toolkit.mixin.compat.CompatMixinPlugin", root.get("plugin").getAsString());

            JsonObject injectors = root.getAsJsonObject("injectors");
            assertNotNull(injectors, "injectors block must be present");
            assertEquals(0, injectors.get("defaultRequire").getAsInt(), "defaultRequire must be 0");

            JsonArray mixins = root.getAsJsonArray("mixins");
            assertNotNull(mixins);
            boolean hasSpecialStorageBus = false;
            for (JsonElement elem : mixins) {
                if ("PartSpecialStorageBusMixin".equals(elem.getAsString())) {
                    hasSpecialStorageBus = true;
                }
            }
            assertTrue(hasSpecialStorageBus, "mixins.ae2toolkit.compat.json must include PartSpecialStorageBusMixin");
        }
    }

    @Test
    void compatMixinPluginSkipsMissingExtendedAeTarget() {
        CompatMixinPlugin plugin = new CompatMixinPlugin();
        assertFalse(
                plugin.shouldApplyMixin(
                        "com.glodblock.github.extendedae.common.parts.base.PartSpecialStorageBus",
                        "com.ae2toolkit.mixin.compat.PartSpecialStorageBusMixin"
                ),
                "PartSpecialStorageBusMixin should not apply when ExtendedAE is absent"
        );
    }

    @Test
    void neoEcoAdapterRejectsNonEcoCpuAndHandlesNullAndDegradedPaths() {
        NeoEcoCraftCpuAdapter adapter = new NeoEcoCraftCpuAdapter();
        ICraftingCPU nonEcoCpu = new DummyCraftingCpu(true);

        assertFalse(adapter.supports(null));
        assertFalse(adapter.supports(nonEcoCpu));
        assertEquals(Optional.empty(), adapter.inspect(null, null));
        assertEquals(Optional.empty(), adapter.inspect(nonEcoCpu, null));

        CraftCpuAdapter.CpuInspection degradedBusy = NeoEcoCraftCpuAdapter.buildDegradedInspection(true, "");
        assertTrue(degradedBusy.degraded());
        assertFalse(degradedBusy.degradedNote().isBlank());
        assertTrue(degradedBusy.pendingTasks().isEmpty());
        assertTrue(degradedBusy.waitingFor().isEmpty());

        CraftCpuAdapter.CpuInspection degradedIdle = NeoEcoCraftCpuAdapter.buildDegradedInspection(false, null);
        assertFalse(degradedIdle.degraded());
        assertEquals("", degradedIdle.degradedNote());

        CraftCpuAdapter.CpuInspection permErr = NeoEcoCraftCpuAdapter.buildDegradedInspection(
                true, "NeoEcoAE permanentExecutionError: EXECUTION_METADATA_LOST"
        );
        assertTrue(permErr.degraded());
        assertTrue(permErr.degradedNote().contains("EXECUTION_METADATA_LOST"));
    }

    @Test
    void extendedAeAndAe2WtLibHelpersDegradeSafelyWhenAbsent() {
        ICraftingProvider provider = new DummyCraftingProvider();
        assertFalse(ExtendedAeCompat.isAssemblerMatrixPattern(null));
        assertFalse(ExtendedAeCompat.isAssemblerMatrixPattern(provider));
        assertTrue(ExtendedAeCompat.readAssemblerMatrixStatus(provider).isEmpty());
        assertTrue(ExtendedAeCompat.inspectAssemblerMatrix(provider).isEmpty());

        assertFalse(Ae2WtLibCompat.isUniversalTerminal(null));
    }

    private static final class DummyCraftingCpu implements ICraftingCPU {
        private final boolean busy;

        private DummyCraftingCpu(boolean busy) {
            this.busy = busy;
        }

        @Override
        public boolean isBusy() {
            return this.busy;
        }

        @Override
        @Nullable
        public CraftingJobStatus getJobStatus() {
            return null;
        }

        @Override
        public void cancelJob() {
        }

        @Override
        public long getAvailableStorage() {
            return 65536L;
        }

        @Override
        public int getCoProcessors() {
            return 4;
        }

        @Override
        @Nullable
        public Component getName() {
            return Component.literal("Mock CPU");
        }

        @Override
        public CpuSelectionMode getSelectionMode() {
            return CpuSelectionMode.ANY;
        }
    }

    private static final class DummyCraftingProvider implements ICraftingProvider {
        @Override
        public List<IPatternDetails> getAvailablePatterns() {
            return List.of();
        }

        @Override
        public boolean pushPattern(IPatternDetails patternDetails, KeyCounter[] inputHolder) {
            return false;
        }

        @Override
        public boolean isBusy() {
            return false;
        }
    }
}
