package com.ae2toolkit.module.builder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多方块蓝图的可自定义配置参数定义与校验工具：
 * 支持数值范围（如尺寸 X/Y/Z、ECO 长度、样板总成数量、并行数）与枚举选项（如 AE2 存储等级、ECO 等级、仓口开关）。
 */
public final class BlueprintConfig {

    public enum ParamType {
        INT,
        CHOICE
    }

    /**
     * 单个可配置参数的元信息。
     * - 对于 INT：使用 min / max / step；
     * - 对于 CHOICE：值为 choices 的下标 [0 .. choices.size()-1]。
     */
    public record ParamDef(
            String key,
            String label,
            ParamType type,
            int defaultValue,
            int min,
            int max,
            int step,
            List<String> choices
    ) {
        public static ParamDef intRange(String key, String label, int def, int min, int max, int step) {
            return new ParamDef(key, label, ParamType.INT, clamp(def, min, max), min, max, Math.max(1, step), List.of());
        }

        public static ParamDef choice(String key, String label, int defaultIndex, List<String> choices) {
            List<String> safe = choices == null ? List.of() : List.copyOf(choices);
            int maxIdx = Math.max(0, safe.size() - 1);
            return new ParamDef(key, label, ParamType.CHOICE, clamp(defaultIndex, 0, maxIdx), 0, maxIdx, 1, safe);
        }

        public static ParamDef toggle(String key, String label, boolean defaultOn) {
            return choice(key, label, defaultOn ? 1 : 0, List.of("关", "开"));
        }

        public int clampValue(int value) {
            if (this.type == ParamType.CHOICE) {
                int maxIdx = Math.max(0, this.choices.size() - 1);
                return clamp(value, 0, maxIdx);
            }
            return clamp(value, this.min, this.max);
        }

        public int stepValue(int current, int delta) {
            if (this.type == ParamType.CHOICE) {
                int size = this.choices.size();
                if (size <= 1) return 0;
                int next = (current + delta) % size;
                return next < 0 ? next + size : next;
            }
            return clampValue(current + delta * this.step);
        }

        public String formatValue(int value) {
            int clamped = clampValue(value);
            if (this.type == ParamType.CHOICE && clamped >= 0 && clamped < this.choices.size()) {
                return this.choices.get(clamped);
            }
            return String.valueOf(clamped);
        }

        private static int clamp(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }

    private BlueprintConfig() {
    }

    public static Map<String, Integer> defaultsFor(List<ParamDef> schema) {
        if (schema == null || schema.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> map = new LinkedHashMap<>();
        for (ParamDef def : schema) {
            map.put(def.key(), def.defaultValue());
        }
        return Collections.unmodifiableMap(map);
    }

    public static Map<String, Integer> normalize(List<ParamDef> schema, Map<String, Integer> raw) {
        if (schema == null || schema.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> map = new LinkedHashMap<>();
        for (ParamDef def : schema) {
            int v = (raw != null && raw.containsKey(def.key())) ? raw.get(def.key()) : def.defaultValue();
            map.put(def.key(), def.clampValue(v));
        }
        return Collections.unmodifiableMap(map);
    }

    public static String summarize(List<ParamDef> schema, Map<String, Integer> values) {
        if (schema == null || schema.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (ParamDef def : schema) {
            if (sb.length() > 0) sb.append(" · ");
            int v = values != null ? values.getOrDefault(def.key(), def.defaultValue()) : def.defaultValue();
            sb.append(def.label()).append(':').append(def.formatValue(v));
        }
        return sb.toString();
    }
}
