package com.kijiji.monitor.domain;

import com.kijiji.monitor.domain.Model.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Versioned rankers and the scoring that turns a candidate into a hit (or drops it). */
public final class Ranking {
    private Ranking() {}

    public record Ranker(String id, String description, boolean expand, boolean requireLexical, double wText,
                         double wSem, double wRecency, double wPrice, double threshold, double minCoverage,
                         boolean negationGuard) {}

    public static final Ranker V1 = new Ranker("V1", "Keyword baseline: all keywords must match (mimics today's saved search)",
            false, true, 1, 0, 0, 0, 0, 0, false);
    public static final Ranker V2 = new Ranker("V2", "V1 + term-graph expansion of each keyword",
            true, true, 1, 0, 0, 0, 0, 0, false);
    public static final Ranker V3 = new Ranker("V3", "Semantic: expansion + concept coverage + recency + price fit + negation guard",
            true, false, 0.45, 0.30, 0.10, 0.15, 0.20, 0.66, true);
    public static final Map<String, Ranker> ALL = Collections.unmodifiableMap(registry());

    private static Map<String, Ranker> registry() {
        Map<String, Ranker> m = new LinkedHashMap<>();
        for (Ranker r : List.of(V1, V2, V3)) m.put(r.id(), r);
        return m;
    }

    public static Ranker byId(String id) {
        Ranker r = ALL.get(id == null ? "V3" : id.toUpperCase());
        if (r == null) throw new IllegalArgumentException("unknown ranker " + id);
        return r;
    }

    public static List<TermGroup> groups(Criteria c, Ranker r, TermGraph graph) {
        List<TermGroup> out = new ArrayList<>();
        for (String kw : c.keywords()) {
            Map<String, Double> terms = new LinkedHashMap<>();
            terms.put(kw, 1.0);
            if (r.expand()) graph.neighbors(kw, 4).forEach((t, w) -> {
                if (!c.keywords().contains(t)) terms.put(t, w); // a keyword must not be satisfied by another keyword
            });
            out.add(new TermGroup(kw, terms));
        }
        return out;
    }

    /** Empty when the candidate is rejected. Reasons double as the user-facing "why this matched". */
    public static Optional<Hit> evaluate(Listing l, Criteria c, double bm25, Ranker r, List<TermGroup> groups, Instant now) {
        if (!c.accepts(l)) return Optional.empty();
        boolean hasKeywords = !groups.isEmpty();
        if (r.requireLexical() && hasKeywords && bm25 <= 0) return Optional.empty();

        List<String> reasons = new ArrayList<>();
        double text = bm25 / (bm25 + 3);
        double sem = 0;
        int covered = 0;
        boolean negated = false;
        var segments = Text.segments(l.text());
        for (TermGroup g : groups) {
            double best = 0;
            String via = null;
            for (var seg : segments) {
                for (var term : g.terms().entrySet()) {
                    int i = seg.indexOf(term.getKey());
                    if (i < 0) continue;
                    if (r.negationGuard() && Text.negated(seg, i)) {
                        negated = true;
                        reasons.add("'" + term.getKey() + "' is negated in the description");
                    } else if (term.getValue() > best) {
                        best = term.getValue();
                        via = term.getKey();
                    }
                }
            }
            sem += best;
            if (best > 0) covered++;
            if (via != null) reasons.add(via.equals(g.keyword()) ? "matches '" + g.keyword() + "'"
                    : "matches '" + g.keyword() + "' via '" + via + "'");
        }
        if (hasKeywords) {
            sem /= groups.size();
            if ((double) covered / groups.size() < r.minCoverage()) return Optional.empty();
        }

        double hours = Math.max(0, Duration.between(l.postedAt(), now).toMinutes() / 60.0);
        double recency = Math.exp(-hours / 72);
        double priceFit = c.maxPrice() == null ? 0.5 : Math.max(0, 1 - 0.5 * l.price() / c.maxPrice());
        double score = r.wText() * text + r.wSem() * sem + r.wRecency() * recency + r.wPrice() * priceFit
                + 0.001 * recency;
        if (negated) score *= 0.2;
        if (hasKeywords && score < r.threshold()) return Optional.empty();

        if (c.maxPrice() != null) reasons.add("price $" + l.price() + " within $" + c.maxPrice());
        if (c.maxKm() != null && l.km() != null) reasons.add(l.km() + " km within " + c.maxKm() + " km");
        if (c.radiusKm() != null) reasons.add("%.0f km from %s".formatted(
                Geo.km(c.lat(), c.lon(), l.lat(), l.lon()), c.city()));
        return Optional.of(new Hit(l, score, reasons));
    }
}
