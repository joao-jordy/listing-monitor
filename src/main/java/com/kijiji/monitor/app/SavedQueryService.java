package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.TermGraph;
import com.kijiji.monitor.port.Ports.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SavedQueryService {
    static final int MAX_PER_USER = 50;
    private final SavedQueries repo;
    private final QueryParser parser;
    private final TermGraph graph;
    private final Telemetry telemetry;
    private final TtlCache<String, Criteria> parseCache = new TtlCache<>(600_000, 5_000);

    public SavedQueryService(SavedQueries repo, QueryParser parser, TermGraph graph, Telemetry telemetry) {
        this.repo = repo; this.parser = parser; this.graph = graph; this.telemetry = telemetry;
        telemetry.gauge("savedqueries.active", () -> repo.active().size());
        telemetry.gauge("cache.parse.hits", () -> parseCache.hits);
        telemetry.gauge("cache.parse.misses", () -> parseCache.misses);
    }

    /** LLM or rules parse, cached: the same text is never parsed twice within 10 minutes. */
    public Criteria parse(String raw) {
        return parseCache.get(raw.trim().toLowerCase(), k -> {
            long t0 = System.nanoTime();
            Criteria c = parser.parse(raw);
            telemetry.time("query.parse.duration", System.nanoTime() - t0);
            return c;
        });
    }

    public SavedQuery save(String userId, String name, String raw, String rankerId) {
        Criteria c = parse(raw);
        Ranking.byId(rankerId); // validates
        var mine = repo.byUser(userId);
        if (mine.size() >= MAX_PER_USER) throw new IllegalArgumentException("saved search limit reached (" + MAX_PER_USER + ")");
        // The graph learns from what users ask for, but one user cannot repeat the same keywords to inflate edges.
        if (mine.stream().noneMatch(q -> q.criteria().keywords().equals(c.keywords()))) graph.observe(c.keywords(), 1);
        var q = new SavedQuery(UUID.randomUUID().toString(), userId, name == null || name.isBlank() ? raw : name,
                raw, c, rankerId, Instant.now(), true);
        repo.save(q);
        telemetry.count("savedqueries.created");
        return q;
    }

    public List<SavedQuery> list(String userId) { return repo.byUser(userId); }
    public boolean delete(String userId, String id) { return repo.delete(userId, id); }
}
