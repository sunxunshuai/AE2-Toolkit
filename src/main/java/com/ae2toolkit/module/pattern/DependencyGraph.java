package com.ae2toolkit.module.pattern;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * 纯 Java 样板依赖图（零 Minecraft/AE2 运行时引用，可在异步工作线程安全运行并独立单元测试）：
 * - 节点：物品/流体全限定键（ITEM）与有效样板（PATTERN）；
 * - 有向边：inputKey -> pattern -> outputKey；
 * - 支持上游查询（谁依赖我）、下游查询（我需要什么）、缺失前置检测与 Tarjan SCC 循环依赖检测。
 */
public final class DependencyGraph {
    public static final int DEFAULT_MAX_DEPTH = 3;
    public static final int MAX_QUERY_DEPTH = 16;
    public static final int MAX_TREE_NODES = 512;
    public static final int MAX_CYCLES = 128;
    public static final int MAX_AFFECTED_SLOTS_PER_MISSING = 16;

    private final int totalPatterns;
    private final int validPatterns;
    private final int invalidPatterns;

    private final Map<String, PatternEntrySnapshot> patternsByKey = new LinkedHashMap<>();
    private final Map<String, List<PatternEntrySnapshot>> producersByItem = new HashMap<>();
    private final Map<String, List<PatternEntrySnapshot>> consumersByItem = new HashMap<>();
    private final Map<String, String> itemDisplayNames = new HashMap<>();
    private final Map<String, Long> networkStock;

    public DependencyGraph(
            @Nullable List<PatternEntrySnapshot> entries,
            @Nullable Map<String, Long> networkStock
    ) {
        this.networkStock = (networkStock == null || networkStock.isEmpty())
                ? Map.of()
                : Map.copyOf(networkStock);

        int total = 0;
        int valid = 0;
        int invalid = 0;

        if (entries != null) {
            for (PatternEntrySnapshot entry : entries) {
                if (entry == null) {
                    continue;
                }
                total++;
                if (!entry.valid()) {
                    invalid++;
                    continue;
                }
                valid++;
                this.patternsByKey.put(entry.patternKey(), entry);

                Set<String> seenInputs = new HashSet<>();
                for (PatternStackRef in : entry.inputs()) {
                    String qk = in.qualifiedKey();
                    this.itemDisplayNames.putIfAbsent(qk, in.displayName());
                    if (seenInputs.add(qk)) {
                        this.consumersByItem.computeIfAbsent(qk, k -> new ArrayList<>()).add(entry);
                    }
                }

                Set<String> seenOutputs = new HashSet<>();
                for (PatternStackRef out : entry.outputs()) {
                    String qk = out.qualifiedKey();
                    this.itemDisplayNames.putIfAbsent(qk, out.displayName());
                    if (seenOutputs.add(qk)) {
                        this.producersByItem.computeIfAbsent(qk, k -> new ArrayList<>()).add(entry);
                    }
                }
            }
        }

        this.totalPatterns = total;
        this.validPatterns = valid;
        this.invalidPatterns = invalid;
    }

    public int getTotalPatterns() {
        return this.totalPatterns;
    }

    public int getValidPatterns() {
        return this.validPatterns;
    }

    public int getInvalidPatterns() {
        return this.invalidPatterns;
    }

    public long getNetworkStock(String qualifiedKey) {
        return this.networkStock.getOrDefault(qualifiedKey, 0L);
    }

    public boolean hasProducer(String qualifiedKey) {
        List<PatternEntrySnapshot> producers = this.producersByItem.get(qualifiedKey);
        return producers != null && !producers.isEmpty();
    }

    public boolean isMissingProducer(String qualifiedKey) {
        return !hasProducer(qualifiedKey) && getNetworkStock(qualifiedKey) <= 0L;
    }

    /**
     * 执行完整综合查询，封装为不可变 DependencyQueryResult。
     */
    public DependencyQueryResult query(@Nullable String targetKey, int maxDepth, boolean includeGlobalAudit) {
        int safeDepth = clampDepth(maxDepth);
        String trimmed = targetKey == null ? "" : targetKey.trim();
        List<DependencyTreeNode> upstream = trimmed.isEmpty() ? List.of() : queryUpstream(trimmed, safeDepth);
        List<DependencyTreeNode> downstream = trimmed.isEmpty() ? List.of() : queryDownstream(trimmed, safeDepth);
        boolean needAudit = includeGlobalAudit || trimmed.isEmpty();
        List<MissingProducerEntry> missing = needAudit ? findMissingProducers() : List.of();
        List<List<String>> cycles = needAudit ? findCycles() : List.of();
        return new DependencyQueryResult(
                trimmed,
                safeDepth,
                this.totalPatterns,
                this.validPatterns,
                this.invalidPatterns,
                upstream,
                downstream,
                missing,
                cycles
        );
    }

    /**
     * 上游查询（谁依赖 targetKey）：
     * 若 targetKey 为 patternKey，则从其产出物出发；若为物品/流体键，则查找所有消耗它的样板并递归展开其产出物的消费者。
     */
    public List<DependencyTreeNode> queryUpstream(String targetKey, int maxDepth) {
        if (targetKey == null || targetKey.isBlank()) {
            return List.of();
        }
        int safeDepth = clampDepth(maxDepth);
        List<DependencyTreeNode> nodes = new ArrayList<>();
        Set<String> visitedItems = new HashSet<>();
        Set<String> visitedPatterns = new HashSet<>();

        PatternEntrySnapshot rootPattern = this.patternsByKey.get(targetKey);
        if (rootPattern != null) {
            int rootIdx = addPatternNode(nodes, 0, -1, rootPattern, 0L, false);
            visitedPatterns.add(rootPattern.patternKey());
            for (PatternStackRef out : rootPattern.outputs()) {
                if (nodes.size() >= MAX_TREE_NODES) {
                    break;
                }
                String outKey = out.qualifiedKey();
                int outIdx = addItemNode(nodes, 0, rootIdx, outKey, out.amount(), false);
                if (safeDepth > 0) {
                    visitedItems.add(outKey);
                    expandUpstreamItem(outKey, outIdx, 0, safeDepth, visitedItems, visitedPatterns, nodes);
                    visitedItems.remove(outKey);
                }
            }
            return nodes;
        }

        String resolvedItem = resolveItemKey(targetKey);
        int rootIdx = addItemNode(nodes, 0, -1, resolvedItem, 0L, false);
        if (safeDepth > 0) {
            visitedItems.add(resolvedItem);
            expandUpstreamItem(resolvedItem, rootIdx, 0, safeDepth, visitedItems, visitedPatterns, nodes);
        }
        return nodes;
    }

    private void expandUpstreamItem(
            String itemKey,
            int itemNodeIdx,
            int currentDepth,
            int maxDepth,
            Set<String> visitedItems,
            Set<String> visitedPatterns,
            List<DependencyTreeNode> nodes
    ) {
        if (currentDepth >= maxDepth || nodes.size() >= MAX_TREE_NODES) {
            return;
        }
        List<PatternEntrySnapshot> consumers = this.consumersByItem.get(itemKey);
        if (consumers == null || consumers.isEmpty()) {
            return;
        }
        int nextDepth = currentDepth + 1;
        for (PatternEntrySnapshot consumer : consumers) {
            if (nodes.size() >= MAX_TREE_NODES) {
                break;
            }
            long consumedAmt = findStackAmount(consumer.inputs(), itemKey);
            if (visitedPatterns.contains(consumer.patternKey())) {
                addPatternNode(nodes, nextDepth, itemNodeIdx, consumer, consumedAmt, true);
                continue;
            }
            int patIdx = addPatternNode(nodes, nextDepth, itemNodeIdx, consumer, consumedAmt, false);
            visitedPatterns.add(consumer.patternKey());

            for (PatternStackRef out : consumer.outputs()) {
                if (nodes.size() >= MAX_TREE_NODES) {
                    break;
                }
                String outKey = out.qualifiedKey();
                boolean isCycle = visitedItems.contains(outKey);
                int outIdx = addItemNode(nodes, nextDepth, patIdx, outKey, out.amount(), isCycle);
                if (!isCycle && nextDepth < maxDepth) {
                    visitedItems.add(outKey);
                    expandUpstreamItem(outKey, outIdx, nextDepth, maxDepth, visitedItems, visitedPatterns, nodes);
                    visitedItems.remove(outKey);
                }
            }
            visitedPatterns.remove(consumer.patternKey());
        }
    }

    /**
     * 下游查询（targetKey 依赖哪些原料与前置样板）：
     * 递归展开至 maxDepth 层，并对每个物品节点附带网络库存与 missingProducer 标记。
     */
    public List<DependencyTreeNode> queryDownstream(String targetKey, int maxDepth) {
        if (targetKey == null || targetKey.isBlank()) {
            return List.of();
        }
        int safeDepth = clampDepth(maxDepth);
        List<DependencyTreeNode> nodes = new ArrayList<>();
        Set<String> visitedItems = new HashSet<>();
        Set<String> visitedPatterns = new HashSet<>();

        PatternEntrySnapshot rootPattern = this.patternsByKey.get(targetKey);
        if (rootPattern != null) {
            int rootIdx = addPatternNode(nodes, 0, -1, rootPattern, 0L, false);
            visitedPatterns.add(rootPattern.patternKey());
            if (safeDepth > 0) {
                for (PatternStackRef in : rootPattern.inputs()) {
                    if (nodes.size() >= MAX_TREE_NODES) {
                        break;
                    }
                    String inKey = in.qualifiedKey();
                    int inIdx = addItemNode(nodes, 1, rootIdx, inKey, in.amount(), false);
                    if (1 < safeDepth) {
                        visitedItems.add(inKey);
                        expandDownstreamItem(inKey, inIdx, 1, safeDepth, visitedItems, visitedPatterns, nodes);
                        visitedItems.remove(inKey);
                    }
                }
            }
            return nodes;
        }

        String resolvedItem = resolveItemKey(targetKey);
        int rootIdx = addItemNode(nodes, 0, -1, resolvedItem, 0L, false);
        if (safeDepth > 0) {
            visitedItems.add(resolvedItem);
            expandDownstreamItem(resolvedItem, rootIdx, 0, safeDepth, visitedItems, visitedPatterns, nodes);
        }
        return nodes;
    }

    private void expandDownstreamItem(
            String itemKey,
            int itemNodeIdx,
            int currentDepth,
            int maxDepth,
            Set<String> visitedItems,
            Set<String> visitedPatterns,
            List<DependencyTreeNode> nodes
    ) {
        if (currentDepth >= maxDepth || nodes.size() >= MAX_TREE_NODES) {
            return;
        }
        List<PatternEntrySnapshot> producers = this.producersByItem.get(itemKey);
        if (producers == null || producers.isEmpty()) {
            return;
        }
        int nextDepth = currentDepth + 1;
        for (PatternEntrySnapshot producer : producers) {
            if (nodes.size() >= MAX_TREE_NODES) {
                break;
            }
            long producedAmt = findStackAmount(producer.outputs(), itemKey);
            if (visitedPatterns.contains(producer.patternKey())) {
                addPatternNode(nodes, nextDepth, itemNodeIdx, producer, producedAmt, true);
                continue;
            }
            int patIdx = addPatternNode(nodes, nextDepth, itemNodeIdx, producer, producedAmt, false);
            visitedPatterns.add(producer.patternKey());

            for (PatternStackRef in : producer.inputs()) {
                if (nodes.size() >= MAX_TREE_NODES) {
                    break;
                }
                String inKey = in.qualifiedKey();
                boolean isCycle = visitedItems.contains(inKey);
                int inIdx = addItemNode(nodes, nextDepth, patIdx, inKey, in.amount(), isCycle);
                if (!isCycle && nextDepth < maxDepth) {
                    visitedItems.add(inKey);
                    expandDownstreamItem(inKey, inIdx, nextDepth, maxDepth, visitedItems, visitedPatterns, nodes);
                    visitedItems.remove(inKey);
                }
            }
            visitedPatterns.remove(producer.patternKey());
        }
    }

    /**
     * 查找全部缺失前置的输入物：在有效样板中被作为输入，但既无任何产出样板又无网络库存（<= 0）。
     */
    public List<MissingProducerEntry> findMissingProducers() {
        if (this.consumersByItem.isEmpty()) {
            return List.of();
        }
        List<String> sortedInputKeys = new ArrayList<>(this.consumersByItem.keySet());
        Collections.sort(sortedInputKeys);

        List<MissingProducerEntry> result = new ArrayList<>();
        for (String inputKey : sortedInputKeys) {
            if (hasProducer(inputKey)) {
                continue;
            }
            long stock = getNetworkStock(inputKey);
            if (stock > 0L) {
                continue;
            }
            List<PatternEntrySnapshot> affected = this.consumersByItem.get(inputKey);
            List<String> affectedKeys = new ArrayList<>(affected.size());
            List<PatternSlotRef> affectedSlots = new ArrayList<>(Math.min(affected.size(), MAX_AFFECTED_SLOTS_PER_MISSING));
            for (PatternEntrySnapshot p : affected) {
                affectedKeys.add(p.patternKey());
                if (affectedSlots.size() < MAX_AFFECTED_SLOTS_PER_MISSING && p.slot() != null) {
                    affectedSlots.add(p.slot());
                }
            }
            result.add(new MissingProducerEntry(
                    inputKey,
                    this.itemDisplayNames.getOrDefault(inputKey, inputKey),
                    stock,
                    affectedKeys,
                    affectedSlots
            ));
        }
        return result;
    }

    /**
     * 使用迭代 Tarjan SCC + 强连通分量内最短环提取检测循环依赖，返回可读环链（例如 [A, B, A]）。
     * 即使面对 1000+ 样板也能在毫秒级完成且不会发生栈溢出。
     */
    public List<List<String>> findCycles() {
        if (this.patternsByKey.isEmpty()) {
            return List.of();
        }

        // 1. 构建紧凑的物品级有向图（inputKey -> outputKey）
        Map<String, Integer> keyToId = new HashMap<>();
        List<String> idToKey = new ArrayList<>();
        List<Set<Integer>> adjSets = new ArrayList<>();

        for (PatternEntrySnapshot pattern : this.patternsByKey.values()) {
            List<PatternStackRef> ins = pattern.inputs();
            List<PatternStackRef> outs = pattern.outputs();
            if (ins.isEmpty() || outs.isEmpty()) {
                continue;
            }
            for (PatternStackRef in : ins) {
                int u = getOrAssignId(in.qualifiedKey(), keyToId, idToKey, adjSets);
                Set<Integer> neighbors = adjSets.get(u);
                for (PatternStackRef out : outs) {
                    int v = getOrAssignId(out.qualifiedKey(), keyToId, idToKey, adjSets);
                    neighbors.add(v);
                }
            }
        }

        int n = idToKey.size();
        if (n == 0) {
            return List.of();
        }

        int[][] adj = new int[n][];
        for (int i = 0; i < n; i++) {
            Set<Integer> set = adjSets.get(i);
            int[] arr = new int[set.size()];
            int idx = 0;
            for (int v : set) {
                arr[idx++] = v;
            }
            Arrays.sort(arr);
            adj[i] = arr;
        }

        // 2. 迭代版 Tarjan 强连通分量分解
        List<List<Integer>> sccs = computeTarjanSccs(n, adj);

        // 3. 对自环（size == 1 且存在 u -> u）与非平凡 SCC（size >= 2）提取规范化代表环
        Set<List<String>> uniqueCycles = new LinkedHashSet<>();
        for (List<Integer> scc : sccs) {
            if (uniqueCycles.size() >= MAX_CYCLES) {
                break;
            }
            if (scc.size() == 1) {
                int u = scc.get(0);
                if (Arrays.binarySearch(adj[u], u) >= 0) {
                    String key = idToKey.get(u);
                    uniqueCycles.add(List.of(key, key));
                }
                continue;
            }

            // 按键名字典序排列分量内节点，确保输出确定性
            scc.sort(Comparator.comparing(idToKey::get));
            boolean[] inScc = new boolean[n];
            for (int node : scc) {
                inScc[node] = true;
            }
            Set<Integer> covered = new HashSet<>();
            for (int start : scc) {
                if (uniqueCycles.size() >= MAX_CYCLES) {
                    break;
                }
                if (covered.contains(start)) {
                    continue;
                }
                List<Integer> cycleIds = findShortestCycleInScc(start, adj, inScc, n);
                if (!cycleIds.isEmpty()) {
                    covered.addAll(cycleIds);
                    uniqueCycles.add(canonicalizeCycle(cycleIds, idToKey));
                }
            }
        }

        List<List<String>> sorted = new ArrayList<>(uniqueCycles);
        sorted.sort(Comparator.comparing(c -> String.join("->", c)));
        return sorted;
    }

    private static int getOrAssignId(
            String key,
            Map<String, Integer> keyToId,
            List<String> idToKey,
            List<Set<Integer>> adjSets
    ) {
        Integer existing = keyToId.get(key);
        if (existing != null) {
            return existing;
        }
        int id = idToKey.size();
        keyToId.put(key, id);
        idToKey.add(key);
        adjSets.add(new HashSet<>());
        return id;
    }

    private static List<List<Integer>> computeTarjanSccs(int n, int[][] adj) {
        int[] index = new int[n];
        Arrays.fill(index, -1);
        int[] lowlink = new int[n];
        boolean[] onStack = new boolean[n];
        int[] tarjanStack = new int[n];
        int tarjanTop = 0;

        int[] callNode = new int[n];
        int[] callEdgeIdx = new int[n];
        int callTop = 0;

        int currentIndex = 0;
        List<List<Integer>> sccs = new ArrayList<>();

        for (int start = 0; start < n; start++) {
            if (index[start] != -1) {
                continue;
            }
            index[start] = currentIndex;
            lowlink[start] = currentIndex;
            currentIndex++;
            tarjanStack[tarjanTop++] = start;
            onStack[start] = true;
            callNode[callTop] = start;
            callEdgeIdx[callTop] = 0;
            callTop++;

            while (callTop > 0) {
                int v = callNode[callTop - 1];
                int edgePos = callEdgeIdx[callTop - 1];
                int[] neighbors = adj[v];

                if (edgePos < neighbors.length) {
                    int w = neighbors[edgePos];
                    callEdgeIdx[callTop - 1] = edgePos + 1;
                    if (index[w] == -1) {
                        index[w] = currentIndex;
                        lowlink[w] = currentIndex;
                        currentIndex++;
                        tarjanStack[tarjanTop++] = w;
                        onStack[w] = true;
                        callNode[callTop] = w;
                        callEdgeIdx[callTop] = 0;
                        callTop++;
                    } else if (onStack[w]) {
                        if (index[w] < lowlink[v]) {
                            lowlink[v] = index[w];
                        }
                    }
                } else {
                    callTop--;
                    if (callTop > 0) {
                        int parent = callNode[callTop - 1];
                        if (lowlink[v] < lowlink[parent]) {
                            lowlink[parent] = lowlink[v];
                        }
                    }
                    if (lowlink[v] == index[v]) {
                        List<Integer> component = new ArrayList<>();
                        while (true) {
                            int w = tarjanStack[--tarjanTop];
                            onStack[w] = false;
                            component.add(w);
                            if (w == v) {
                                break;
                            }
                        }
                        sccs.add(component);
                    }
                }
            }
        }
        return sccs;
    }

    /**
     * 在强连通分量内通过 BFS 从 start 寻找回到 start 的最短初级环（返回不含末尾重复 start 的节点序）。
     */
    private static List<Integer> findShortestCycleInScc(int start, int[][] adj, boolean[] inScc, int n) {
        int[] parent = new int[n];
        Arrays.fill(parent, -1);
        boolean[] visited = new boolean[n];
        Deque<Integer> queue = new ArrayDeque<>();

        for (int next : adj[start]) {
            if (!inScc[next]) {
                continue;
            }
            if (next == start) {
                return List.of(start);
            }
            if (!visited[next]) {
                visited[next] = true;
                parent[next] = start;
                queue.addLast(next);
            }
        }

        while (!queue.isEmpty()) {
            int cur = queue.pollFirst();
            for (int next : adj[cur]) {
                if (!inScc[next]) {
                    continue;
                }
                if (next == start) {
                    List<Integer> path = new ArrayList<>();
                    int node = cur;
                    while (node != start && node != -1) {
                        path.add(node);
                        node = parent[node];
                    }
                    path.add(start);
                    Collections.reverse(path);
                    return path;
                }
                if (!visited[next]) {
                    visited[next] = true;
                    parent[next] = cur;
                    queue.addLast(next);
                }
            }
        }
        return List.of();
    }

    /**
     * 将环旋转至字典序最小键作为起点，并在末尾闭合起点：[min, ..., min]。
     */
    private static List<String> canonicalizeCycle(List<Integer> cycleIds, List<String> idToKey) {
        int size = cycleIds.size();
        int minPos = 0;
        String minKey = idToKey.get(cycleIds.get(0));
        for (int i = 1; i < size; i++) {
            String candidate = idToKey.get(cycleIds.get(i));
            if (candidate.compareTo(minKey) < 0) {
                minKey = candidate;
                minPos = i;
            }
        }
        List<String> chain = new ArrayList<>(size + 1);
        for (int i = 0; i < size; i++) {
            chain.add(idToKey.get(cycleIds.get((minPos + i) % size)));
        }
        chain.add(minKey);
        return List.copyOf(chain);
    }

    private String resolveItemKey(String rawKey) {
        if (this.producersByItem.containsKey(rawKey)
                || this.consumersByItem.containsKey(rawKey)
                || this.itemDisplayNames.containsKey(rawKey)
                || this.networkStock.containsKey(rawKey)) {
            return rawKey;
        }
        String asItem = "item:" + rawKey;
        if (this.producersByItem.containsKey(asItem)
                || this.consumersByItem.containsKey(asItem)
                || this.itemDisplayNames.containsKey(asItem)
                || this.networkStock.containsKey(asItem)) {
            return asItem;
        }
        String asFluid = "fluid:" + rawKey;
        if (this.producersByItem.containsKey(asFluid)
                || this.consumersByItem.containsKey(asFluid)
                || this.itemDisplayNames.containsKey(asFluid)
                || this.networkStock.containsKey(asFluid)) {
            return asFluid;
        }
        return rawKey;
    }

    private int addItemNode(
            List<DependencyTreeNode> nodes,
            int depth,
            int parentIndex,
            String qualifiedKey,
            long amount,
            boolean cycle
    ) {
        int idx = nodes.size();
        long stock = getNetworkStock(qualifiedKey);
        boolean missing = !hasProducer(qualifiedKey) && stock <= 0L;
        String label = this.itemDisplayNames.getOrDefault(qualifiedKey, qualifiedKey);
        nodes.add(new DependencyTreeNode(
                depth,
                parentIndex,
                DependencyTreeNode.NodeKind.ITEM,
                qualifiedKey,
                label,
                amount,
                null,
                cycle,
                stock,
                missing
        ));
        return idx;
    }

    private int addPatternNode(
            List<DependencyTreeNode> nodes,
            int depth,
            int parentIndex,
            PatternEntrySnapshot pattern,
            long amount,
            boolean cycle
    ) {
        int idx = nodes.size();
        nodes.add(new DependencyTreeNode(
                depth,
                parentIndex,
                DependencyTreeNode.NodeKind.PATTERN,
                pattern.patternKey(),
                pattern.displayLabel(),
                amount,
                pattern.slot(),
                cycle,
                0L,
                false
        ));
        return idx;
    }

    private static long findStackAmount(List<PatternStackRef> stacks, String qualifiedKey) {
        for (PatternStackRef ref : stacks) {
            if (ref.qualifiedKey().equals(qualifiedKey)) {
                return ref.amount();
            }
        }
        return 0L;
    }

    private static int clampDepth(int maxDepth) {
        if (maxDepth < 0) {
            return DEFAULT_MAX_DEPTH;
        }
        return Math.min(maxDepth, MAX_QUERY_DEPTH);
    }
}
