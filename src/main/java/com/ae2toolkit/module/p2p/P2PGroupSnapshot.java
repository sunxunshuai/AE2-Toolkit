package com.ae2toolkit.module.p2p;

import java.util.List;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 按频段分组的 P2P 逻辑视图快照（含类型、输入端、全部输出端与问题标记列表）。
 */
public record P2PGroupSnapshot(
        short frequency,
        P2PType p2pType,
        ResourceLocation iconItemId,
        String displayName,
        @Nullable P2PEndpointSnapshot input,
        List<P2PEndpointSnapshot> outputs,
        List<P2PIssue> issues
) {
    public P2PGroupSnapshot {
        displayName = displayName == null ? "" : displayName;
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    /**
     * 将 16-bit 频段格式化为 4 位大写十六进制（如 "A3F1"；未调谐 0 显示 "0000"）。
     */
    public String frequencyHex() {
        return formatFrequencyHex(this.frequency);
    }

    public static String formatFrequencyHex(short freq) {
        return String.format(Locale.ROOT, "%04X", freq & 0xFFFF);
    }

    public boolean hasProblems() {
        for (P2PIssue issue : this.issues) {
            if (issue != P2PIssue.CROSS_DIMENSION) {
                return true;
            }
        }
        return false;
    }
}
