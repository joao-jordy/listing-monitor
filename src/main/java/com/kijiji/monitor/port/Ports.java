package com.kijiji.monitor.port;

import com.kijiji.monitor.domain.Model.*;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Outbound ports. Adapters implement these; the application core only knows these interfaces. */
public final class Ports {
    private Ports() {}

    public interface ListingIndex {
        void index(Listing l);
        /** Hard filters plus BM25 over term groups. onlyId restricts to one listing (alert path). */
        List<Candidate> candidates(Criteria c, List<TermGroup> groups, boolean requireLexical, String onlyId);
        int size();
        List<Listing> latest(int n);
    }

    public interface SavedQueries {
        void save(SavedQuery q);
        List<SavedQuery> byUser(String userId);
        List<SavedQuery> active();
        boolean delete(String userId, String id);
        /** Replace the criteria of an EXISTING saved search atomically. False if it no longer exists (e.g. deleted meanwhile): never inserts. */
        boolean updateCriteria(String userId, String id, Criteria criteria);
    }

    public interface Alerts {
        /** False when this (query, listing) pair already alerted. */
        boolean addIfAbsent(Alert a);
        List<Alert> byUser(String userId, int n);
    }

    public interface Notifier { void notify(Alert a); }

    /** Alert handler that may fail: a thrown exception means "not delivered, redeliver" (nack). */
    public interface AlertHandler { void accept(Alert a) throws Exception; }

    /** Durable hop between matching and delivery. At-least-once, so consumers must be idempotent. */
    public interface AlertQueue {
        void publish(Alert a);
        void subscribe(AlertHandler handler);
    }

    /** Last mile to the user (email, push provider). Throw on failure so the queue retries, then dead-letters. */
    public interface Gateway { void deliver(Alert a) throws Exception; }

    public interface QueryParser { Criteria parse(String text); }

    public interface ListingStream {
        void publish(Listing l);
        void subscribe(Consumer<Listing> handler);
    }

    /** Command side: system of record for listings. Implementations must make the change durable and publish an event. */
    public interface ListingCatalog { void save(Listing l); }

    public interface Telemetry {
        void count(String name, String... tags);
        void time(String name, long nanos, String... tags);
        void gauge(String name, Supplier<Number> value);
    }
}
