package com.ae2toolkit.compat.neoecoae;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.module.craft.CraftCpuAdapter;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/**
 * NeoEcoAE 合成 CPU 适配器（边界安全类）：
 * - 本类不直接导入 cn.dancingsnow.neoecoae.*，因此即使在未安装 NeoEcoAE 的测试环境中实例化或调用 supports/inspect 也不会抛出 NoClassDefFoundError；
 * - 仅当确认 CPU 实例为 NeoEcoAE ECOCraftingCPU 时，才委托给类型化检查器 NeoEcoCpuInspector 读取内部执行状态；
 * - 反射失败或 job 不可读时平滑降级为 degraded = true，绝不崩溃。
 */
public final class NeoEcoCraftCpuAdapter implements CraftCpuAdapter {
    public static final NeoEcoCraftCpuAdapter INSTANCE = new NeoEcoCraftCpuAdapter();

    private static final String ECO_API_CPU_CLASS_NAME =
            "cn.dancingsnow.neoecoae.api.me.ECOCraftingCPU";
    private static final String ECO_CONCRETE_CPU_CLASS_NAME =
            "cn.dancingsnow.neoecoae.crafting.execution.ECOCraftingCPU";

    @Nullable
    private static final Class<?> ECO_API_CPU_CLASS = resolveClass(ECO_API_CPU_CLASS_NAME);
    @Nullable
    private static final Class<?> ECO_CONCRETE_CPU_CLASS = resolveClass(ECO_CONCRETE_CPU_CLASS_NAME);

    public NeoEcoCraftCpuAdapter() {
    }

    @Override
    public boolean supports(@Nullable ICraftingCPU cpu) {
        if (cpu == null) {
            return false;
        }
        return (ECO_CONCRETE_CPU_CLASS != null && ECO_CONCRETE_CPU_CLASS.isInstance(cpu))
                || (ECO_API_CPU_CLASS != null && ECO_API_CPU_CLASS.isInstance(cpu));
    }

    @Override
    public Optional<CpuInspection> inspect(@Nullable ICraftingCPU cpu, @Nullable IGrid grid) {
        if (cpu == null || !supports(cpu)) {
            return Optional.empty();
        }
        if (ECO_CONCRETE_CPU_CLASS != null && ECO_CONCRETE_CPU_CLASS.isInstance(cpu)) {
            try {
                return NeoEcoCpuInspector.inspectConcrete(cpu, grid);
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("compat.neoecoae.inspect",
                        "Failed to inspect NeoEcoAE ECOCraftingCPU; degrading gracefully", t);
                return Optional.of(buildDegradedInspection(
                        safeIsBusy(cpu),
                        "NeoEcoAE job internals unavailable; fallback to provider-side rules"
                ));
            }
        }
        return Optional.of(buildDegradedInspection(
                safeIsBusy(cpu),
                "Unsupported NeoEcoAE CPU implementation (" + cpu.getClass().getSimpleName()
                        + "); fallback to provider-side rules"
        ));
    }

    /**
     * 构造一个安全的降级 CpuInspection（用于在内部字段不可读或版本差异时避免崩溃）。
     */
    public static CpuInspection buildDegradedInspection(boolean busy, @Nullable String reason) {
        String note = (reason == null || reason.isBlank())
                ? "NeoEcoAE job internals unavailable; fallback to provider-side rules"
                : reason;
        return new CpuInspection(
                false,
                false,
                0L,
                0L,
                null,
                null,
                Map.of(),
                Map.of(),
                null,
                null,
                busy,
                busy ? note : ""
        );
    }

    private static boolean safeIsBusy(ICraftingCPU cpu) {
        try {
            return cpu.isBusy();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Nullable
    private static Class<?> resolveClass(String name) {
        try {
            return Class.forName(name, false, NeoEcoCraftCpuAdapter.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }
}
