package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.TermGraph;
import com.kijiji.monitor.port.Ports.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/** Listing arrives, gets indexed, then is matched against every active saved query. */
public final class MatchService {
    private final ListingIndex index;
    private final SavedQueries queries;
    private final Alerts alerts;
    private final Notifier notifier;
    private final ListingStream stream;
    private final ListingCatalog catalog;
    private final TermGraph graph;
    private final Telemetry telemetry;
    private final ExecutorService fanout; // virtual threads

    public MatchService(ListingIndex index, SavedQueries queries, Alerts alerts, Notifier notifier,
                        ListingStream stream, ListingCatalog catalog, TermGraph graph, Telemetry telemetry, ExecutorService fanout) {
        this.index = index; this.queries = queries; this.alerts = alerts; this.notifier = notifier;
        this.stream = stream; this.catalog = catalog; this.graph = graph; this.telemetry = telemetry; this.fanout = fanout;
        stream.subscribe(this::handle);
    }

    /** Command: write to the catalog (system of record). The change reaches the read side through the event stream. */
    public void submit(Listing l) { catalog.save(l); telemetry.count("listings.submitted"); }

    void handle(Listing l) {
        long t0 = System.nanoTime();
        index.index(l); // projection: update the read model (idempotent, safe under at-least-once delivery)
        telemetry.time("projection.lag", Duration.between(l.postedAt(), Instant.now()).toNanos());
        telemetry.count("listings.ingested", "category", l.category().name());
        List<Future<?>> work = new ArrayList<>();
        for (SavedQuery q : queries.active()) {
            if (!q.criteria().accepts(l)) continue; // cheap hard-filter prefilter before any Lucene work
            work.add(fanout.submit(() -> matchOne(q, l)));
        }
        for (Future<?> f : work) {
            try { f.get(); } catch (Exception e) { telemetry.count("match.errors"); }
        }
        telemetry.time("listing.handle.duration", System.nanoTime() - t0);
    }

    private void matchOne(SavedQuery q, Listing l) {
        long t0 = System.nanoTime();
        var ranker = Ranking.byId(q.rankerId());
        var groups = Ranking.groups(q.criteria(), ranker, graph);
        var cands = index.candidates(q.criteria(), groups, ranker.requireLexical(), l.id());
        telemetry.time("match.duration", System.nanoTime() - t0, "ranker", ranker.id());
        for (Candidate cd : cands) {
            Ranking.evaluate(cd.listing(), q.criteria(), cd.bm25(), ranker, groups, Instant.now()).ifPresent(hit -> {
                long latency = Duration.between(l.postedAt(), Instant.now()).toMillis();
                var alert = new Alert(UUID.randomUUID().toString(), q.id(), q.name(), q.userId(), l, hit.score(),
                        ranker.id(), hit.reasons(), Instant.now(), latency);
                if (alerts.addIfAbsent(alert)) {
                    notifier.notify(alert);
                    telemetry.count("alerts.sent", "ranker", ranker.id());
                    telemetry.time("alert.latency", latency * 1_000_000L, "ranker", ranker.id());
                }
            });
        }
    }
}
