package com.kijiji.monitor.domain;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Co-occurrence graph of relevant terms. Edges come from three sources:
 * hand-written seeds, listing text (corpus), and the queries users save (query log).
 * Used to expand a query keyword into related terms with a weight.
 */
public final class TermGraph {
    private static final Map<String, List<String>> SEEDS = Map.ofEntries(
            Map.entry("pet", List.of("cat", "dog", "animal", "furry")),
            Map.entry("friendly", List.of("welcome", "allow")),
            Map.entry("suv", List.of("crossover", "awd", "family", "seating")),
            Map.entry("laptop", List.of("notebook", "macbook")),
            Map.entry("gaming", List.of("rtx", "gpu", "fps")),
            Map.entry("cheap", List.of("affordable", "budget")),
            Map.entry("apartment", List.of("condo", "suite", "unit")),
            Map.entry("iphone", List.of("apple", "ios")));
    private static final double SEED_WEIGHT = 0.8, LEARNED_CAP = 0.6, MIN_LEARNED = 0.45;
    private static final int MIN_SUPPORT = 4;

    private final Map<String, LongAdder> count = new ConcurrentHashMap<>();
    private final Map<String, Map<String, LongAdder>> adj = new ConcurrentHashMap<>();

    /** Record that these terms appeared together (one listing, or one saved query). */
    public void observe(Collection<String> tokens, int weight) {
        var distinct = new TreeSet<>(tokens);
        if (distinct.size() > 40) return;
        for (String a : distinct) {
            count.computeIfAbsent(a, k -> new LongAdder()).add(weight);
            for (String b : distinct) {
                if (!a.equals(b)) adj.computeIfAbsent(a, k -> new ConcurrentHashMap<>())
                        .computeIfAbsent(b, k -> new LongAdder()).add(weight);
            }
        }
    }

    /** Up to n related terms, strongest first. Seeds outrank learned edges. */
    public Map<String, Double> neighbors(String term, int n) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (String s : SEEDS.getOrDefault(term, List.of())) out.put(Text.norm(s), SEED_WEIGHT);
        var edges = adj.get(term);
        if (edges != null) {
            double ca = count.get(term).sum();
            edges.entrySet().stream()
                    .filter(e -> e.getValue().sum() >= MIN_SUPPORT)
                    .map(e -> Map.entry(e.getKey(),
                            LEARNED_CAP * e.getValue().sum() / Math.sqrt(ca * count.get(e.getKey()).sum())))
                    .filter(e -> e.getValue() >= MIN_LEARNED && !out.containsKey(e.getKey()))
                    .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                    .forEach(e -> out.put(e.getKey(), Math.min(LEARNED_CAP, e.getValue())));
        }
        var limited = new LinkedHashMap<String, Double>();
        out.entrySet().stream().limit(n).forEach(e -> limited.put(e.getKey(), e.getValue()));
        return limited;
    }

    public int nodes() { return count.size(); }
}
