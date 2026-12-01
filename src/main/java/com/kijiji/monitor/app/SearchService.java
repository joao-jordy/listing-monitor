package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.Ranking.Ranker;
import com.kijiji.monitor.domain.TermGraph;
import com.kijiji.monitor.port.Ports.*;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

public final class SearchService {
    public record Result(int total, List<Hit> hits) {}

    private final ListingIndex index;
    private final TermGraph graph;
    private final Telemetry telemetry;
    private final TtlCache<String, Result> cache = new TtlCache<>(5_000, 500);

    public SearchService(ListingIndex index, TermGraph graph, Telemetry telemetry) {
        this.index = index; this.graph = graph; this.telemetry = telemetry;
        telemetry.gauge("cache.search.hits", () -> cache.hits);
        telemetry.gauge("cache.search.misses", () -> cache.misses);
    }

    /** Uncached: used by eval and compare so results are reproducible. */
    public Result search(Criteria c, Ranker r, int k) {
        long t0 = System.nanoTime();
        var groups = Ranking.groups(c, r, graph);
        Instant now = Instant.now();
        List<Hit> all = index.candidates(c, groups, r.requireLexical(), null).stream()
                .flatMap(cd -> Ranking.evaluate(cd.listing(), c, cd.bm25(), r, groups, now).stream())
                .sorted(Comparator.comparingDouble(Hit::score).reversed())
                .toList();
        telemetry.time("search.duration", System.nanoTime() - t0, "ranker", r.id());
        return new Result(all.size(), all.stream().limit(k).toList());
    }

    public Result cachedSearch(Criteria c, Ranker r, int k) {
        return cache.get(c + "|" + r.id() + "|" + k, key -> search(c, r, k));
    }
}
