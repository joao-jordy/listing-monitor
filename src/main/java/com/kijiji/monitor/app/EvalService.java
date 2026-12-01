package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.Ranking.Ranker;
import com.kijiji.monitor.port.Ports.ListingIndex;

import java.util.*;
import java.util.function.Predicate;

/**
 * Offline ranking evaluation and before/after comparison.
 * Ground truth comes from structured listing attributes that the index never sees,
 * the way a human labeler would judge the text.
 */
public final class EvalService {
    public record Golden(String query, Predicate<Listing> relevant) {}

    public record Metrics(String ranker, String query, int hits, int relevantTotal, double precision, double precisionAt10,
                          double recall, double ndcgAt10, double mrr) {}

    public record Diff(List<Hit> before, List<Hit> after, List<String> gained, List<String> lost,
                       int beforeTotal, int afterTotal, Metrics beforeMetrics, Metrics afterMetrics) {}

    private final SearchService search;
    private final SavedQueryService queries;
    private final ListingIndex index;
    private final List<Golden> golden;

    public EvalService(SearchService search, SavedQueryService queries, ListingIndex index, List<Golden> golden) {
        this.search = search; this.queries = queries; this.index = index; this.golden = golden;
    }

    public List<Golden> golden() { return golden; }

    public List<Metrics> run() {
        List<Metrics> out = new ArrayList<>();
        for (Golden g : golden) for (Ranker r : Ranking.ALL.values()) out.add(metrics(g, r));
        return out;
    }

    public Metrics metrics(Golden g, Ranker r) {
        Criteria c = queries.parse(g.query());
        var res = search.search(c, r, Integer.MAX_VALUE);
        return score(r.id(), g, res.hits(), index.latest(Integer.MAX_VALUE));
    }

    static Metrics score(String ranker, Golden g, List<Hit> hits, List<Listing> corpus) {
        long relevantTotal = corpus.stream().filter(g.relevant()).count();
        int tp = 0, tpAt10 = 0;
        double dcg = 0, mrr = 0;
        for (int i = 0; i < hits.size(); i++) {
            if (!g.relevant().test(hits.get(i).listing())) continue;
            tp++;
            if (i < 10) { tpAt10++; dcg += 1 / (Math.log(i + 2) / Math.log(2)); }
            if (mrr == 0) mrr = 1.0 / (i + 1);
        }
        double idcg = 0;
        for (int i = 0; i < Math.min(10, relevantTotal); i++) idcg += 1 / (Math.log(i + 2) / Math.log(2));
        int at10 = Math.min(10, hits.size());
        return new Metrics(ranker, g.query(), hits.size(), (int) relevantTotal,
                hits.isEmpty() ? 0 : (double) tp / hits.size(),
                at10 == 0 ? 0 : (double) tpAt10 / at10,
                relevantTotal == 0 ? 0 : (double) tp / relevantTotal,
                idcg == 0 ? 0 : dcg / idcg, mrr);
    }

    /** Same query, two rankers, same corpus: which listings appear or disappear. */
    public Diff compare(String raw, String before, String after, int k) {
        Criteria c = queries.parse(raw);
        var a = search.search(c, Ranking.byId(before), Integer.MAX_VALUE);
        var b = search.search(c, Ranking.byId(after), Integer.MAX_VALUE);
        Set<String> ida = new LinkedHashSet<>(), idb = new LinkedHashSet<>();
        a.hits().forEach(h -> ida.add(h.listing().id()));
        b.hits().forEach(h -> idb.add(h.listing().id()));
        List<String> gained = idb.stream().filter(id -> !ida.contains(id)).toList();
        List<String> lost = ida.stream().filter(id -> !idb.contains(id)).toList();
        var g = golden.stream().filter(x -> x.query().equalsIgnoreCase(raw.trim())).findFirst();
        Metrics ma = g.map(x -> score(before, x, a.hits(), index.latest(Integer.MAX_VALUE))).orElse(null);
        Metrics mb = g.map(x -> score(after, x, b.hits(), index.latest(Integer.MAX_VALUE))).orElse(null);
        return new Diff(a.hits().stream().limit(k).toList(), b.hits().stream().limit(k).toList(),
                gained, lost, a.total(), b.total(), ma, mb);
    }
}
