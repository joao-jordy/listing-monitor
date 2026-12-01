package com.kijiji.monitor.adapter.memory;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.port.Ports.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/** Default adapters: everything in process memory. Swap for Firestore / Pub/Sub adapters via env. */
public final class MemoryAdapters {
    private MemoryAdapters() {}

    public static final class SavedQueriesMem implements SavedQueries {
        private final Map<String, SavedQuery> byId = new ConcurrentHashMap<>();
        @Override public void save(SavedQuery q) { byId.put(q.id(), q); }
        @Override public List<SavedQuery> byUser(String u) {
            return byId.values().stream().filter(q -> q.userId().equals(u))
                    .sorted(Comparator.comparing(SavedQuery::createdAt).reversed()).toList();
        }
        @Override public boolean updateCriteria(String u, String id, Criteria c) {
            boolean[] done = {false};
            byId.computeIfPresent(id, (k, q) -> {
                if (!q.userId().equals(u)) return q;
                done[0] = true;
                return new SavedQuery(q.id(), q.userId(), q.name(), q.raw(), c, q.rankerId(), q.createdAt(), q.active());
            });
            return done[0];
        }
        @Override public List<SavedQuery> active() { return byId.values().stream().filter(SavedQuery::active).toList(); }
        @Override public boolean delete(String u, String id) {
            var q = byId.get(id);
            return q != null && q.userId().equals(u) && byId.remove(id) != null;
        }
    }

    public static final class AlertsMem implements Alerts {
        private final List<Alert> all = new CopyOnWriteArrayList<>();
        private final Set<String> keys = ConcurrentHashMap.newKeySet();
        @Override public boolean addIfAbsent(Alert a) {
            if (!keys.add(a.queryId() + "|" + a.listing().id())) return false;
            all.add(a);
            return true;
        }
        @Override public List<Alert> byUser(String u, int n) {
            var out = new ArrayList<>(all.stream().filter(a -> a.userId().equals(u)).toList());
            out.sort(Comparator.comparing(Alert::createdAt).reversed());
            return out.subList(0, Math.min(n, out.size()));
        }
    }

    /** In-process event bus on virtual threads. Same contract as the Pub/Sub adapter. */
    public static final class StreamMem implements ListingStream {
        private final List<Consumer<Listing>> handlers = new CopyOnWriteArrayList<>();
        private final ExecutorService exec;
        public StreamMem(ExecutorService exec) { this.exec = exec; }
        @Override public void publish(Listing l) { handlers.forEach(h -> exec.submit(() -> h.accept(l))); }
        @Override public void subscribe(Consumer<Listing> h) { handlers.add(h); }
    }

    /** No database: "saving" just publishes the event. Used with STORE/CATALOG adapter = memory. */
    public static final class CatalogDirect implements ListingCatalog {
        private final ListingStream stream;
        public CatalogDirect(ListingStream stream) { this.stream = stream; }
        @Override public void save(Listing l) { stream.publish(l); }
    }

    /** In-process alert queue with the same contract as Pub/Sub: retry on handler failure, then dead-letter (counted). */
    public static final class AlertQueueMem implements AlertQueue {
        private static final int MAX_ATTEMPTS = 5;
        private final List<AlertHandler> handlers = new CopyOnWriteArrayList<>();
        private final ExecutorService exec;
        private final Telemetry telemetry;
        public AlertQueueMem(ExecutorService exec, Telemetry telemetry) { this.exec = exec; this.telemetry = telemetry; }
        @Override public void publish(Alert a) {
            telemetry.count("notifications.published");
            handlers.forEach(h -> exec.submit(() -> {
                for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                    try { h.accept(a); return; }
                    catch (Exception e) { try { Thread.sleep(50L * attempt); } catch (InterruptedException ie) { return; } }
                }
                telemetry.count("notifications.dead");
            }));
        }
        @Override public void subscribe(AlertHandler h) { handlers.add(h); }
    }
}
