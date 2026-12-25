package com.ae2toolkit.module.pattern;

import org.jetbrains.annotations.Nullable;

/**
 * 依赖树（上游/下游查询）的扁平化节点记录。
 * parentIndex 指向结果列表中父节点的下标（根节点为 -1），便于客户端按树形缩进渲染。
 */
public record DependencyTreeNode(
        int depth,
        int parentIndex,
        NodeKind nodeKind,
        String key,
        String label,
        long amount,
        @Nullable PatternSlotRef slotRef,
        boolean cycle,
        long networkStored,
        boolean missingProducer
) {
    public enum NodeKind {
        ITEM,
        PATTERN;

        public static NodeKind byOrdinal(int idx) {
            NodeKind[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : ITEM;
        }
    }

    public DependencyTreeNode {
        nodeKind = nodeKind != null ? nodeKind : NodeKind.ITEM;
        key = key != null ? key : "";
        label = (label == null || label.isBlank()) ? key : label;
        amount = Math.max(0L, amount);
        networkStored = Math.max(0L, networkStored);
    }
}
