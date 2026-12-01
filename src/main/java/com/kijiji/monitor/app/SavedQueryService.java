package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.TermGraph;
import com.kijiji.monitor.port.Ports.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

public final class SavedQueryService {
    static final int MAX_PER_USER = 50;
    private final SavedQueries repo;
    private final QueryParser parser;      // fast and deterministic (rules): used on the interactive search path
    private final QueryParser smartParser; // LLM chain, slow and variable (seconds): used once per saved search, in the background
    private final ExecutorService background;
    private final TermGraph graph;
    private final Telemetry telemetry;
    private final TtlCache<String, Criteria> parseCache = new TtlCache<>(600_000, 5_000);
    private final TtlCache<String, Criteria> smartCache = new TtlCache<>(3_600_000, 5_000);

    public SavedQueryService(SavedQueries repo, QueryParser parser, TermGraph graph, Telemetry telemetry) {
        this(repo, parser, null, null, graph, telemetry);
    }

    public SavedQueryService(SavedQueries repo, QueryParser parser, QueryParser smartParser, ExecutorService background,
                             TermGraph graph, Telemetry telemetry) {
        this.repo = repo; this.parser = parser; this.smartParser = smartParser; this.background = background;
        this.graph = graph; this.telemetry = telemetry;
        telemetry.gauge("savedqueries.active", () -> repo.active().size());
        telemetry.gauge("cache.parse.hits", parseCache.hits::get);
        telemetry.gauge("cache.parse.misses", parseCache.misses::get);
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
        if (smartParser != null && background != null) background.submit(() -> enrich(q));
        return q;
    }

    /** Upgrade a saved search with the LLM's reading of it. The user already has a working search from the rules. */
    private void enrich(SavedQuery q) {
        try {
            Criteria smart = smartCache.get(q.raw().trim().toLowerCase(), k -> smartParser.parse(q.raw()));
            if (smart.equals(q.criteria())) { telemetry.count("savedqueries.enriched", "result", "same"); return; }
            // The user may have deleted the search while the model was thinking: never resurrect it.
            if (repo.byUser(q.userId()).stream().noneMatch(x -> x.id().equals(q.id()))) return;
            repo.save(new SavedQuery(q.id(), q.userId(), q.name(), q.raw(), smart, q.rankerId(), q.createdAt(), q.active()));
            telemetry.count("savedqueries.enriched", "result", "upgraded");
        } catch (Exception e) {
            telemetry.count("savedqueries.enriched", "result", "error");
        }
    }

    public List<SavedQuery> list(String userId) { return repo.byUser(userId); }
    public boolean delete(String userId, String id) { return repo.delete(userId, id); }
}
