package com.ae2toolkit.module.pattern;

import java.util.ArrayList;
import java.util.List;

/**
 * 样板依赖图查询结果（不可变快照，供异步线程计算后经 PagedSnapshotCodec 发往客户端）。
 */
public record DependencyQueryResult(
        String queryKey,
        int maxDepth,
        int totalPatterns,
        int validPatterns,
        int invalidPatterns,
        List<DependencyTreeNode> upstreamNodes,
        List<DependencyTreeNode> downstreamNodes,
        List<MissingProducerEntry> missingProducers,
        List<List<String>> cycles
) {
    public DependencyQueryResult {
        queryKey = queryKey != null ? queryKey : "";
        maxDepth = Math.max(0, maxDepth);
        totalPatterns = Math.max(0, totalPatterns);
        validPatterns = Math.max(0, validPatterns);
        invalidPatterns = Math.max(0, invalidPatterns);
        upstreamNodes = upstreamNodes == null ? List.of() : List.copyOf(upstreamNodes);
        downstreamNodes = downstreamNodes == null ? List.of() : List.copyOf(downstreamNodes);
        missingProducers = missingProducers == null ? List.of() : List.copyOf(missingProducers);
        if (cycles == null || cycles.isEmpty()) {
            cycles = List.of();
        } else {
            List<List<String>> immutableCycles = new ArrayList<>(cycles.size());
            for (List<String> chain : cycles) {
                immutableCycles.add(chain == null ? List.of() : List.copyOf(chain));
            }
            cycles = List.copyOf(immutableCycles);
        }
    }
}
