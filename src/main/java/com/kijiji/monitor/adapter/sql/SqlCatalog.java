package com.kijiji.monitor.adapter.sql;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kijiji.monitor.domain.Model.Listing;
import com.kijiji.monitor.port.Ports.ListingCatalog;
import com.kijiji.monitor.port.Ports.ListingStream;
import com.kijiji.monitor.port.Ports.Telemetry;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * CQRS command side: relational system of record for listings plus a transactional outbox.
 * The listing row and its event are written in ONE transaction; a relay publishes outbox rows to the
 * event stream (at-least-once). Read models (Lucene index, alerts) are projections and eventually consistent.
 */
public final class SqlCatalog implements ListingCatalog {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final String url, user, password;
    private final ListingStream stream;

    public SqlCatalog(String url, String user, String password, ListingStream stream, Telemetry telemetry) {
        this.url = url; this.user = user; this.password = password; this.stream = stream;
        migrate();
        telemetry.gauge("outbox.pending", this::pending);
        Thread.ofVirtual().name("outbox-relay").start(this::relayLoop);
    }

    private Connection connect() throws SQLException { return DriverManager.getConnection(url, user, password); }

    private void migrate() {
        for (int attempt = 0; ; attempt++) {
            try (var c = connect(); var st = c.createStatement()) {
                st.execute("""
                    CREATE TABLE IF NOT EXISTS listings (
                      id TEXT PRIMARY KEY, category TEXT NOT NULL, title TEXT NOT NULL, description TEXT,
                      price INT NOT NULL, km INT, city TEXT NOT NULL, posted_at TIMESTAMPTZ NOT NULL, doc TEXT NOT NULL)""");
                st.execute("""
                    CREATE TABLE IF NOT EXISTS outbox (
                      id BIGSERIAL PRIMARY KEY, payload TEXT NOT NULL,
                      created_at TIMESTAMPTZ NOT NULL DEFAULT now(), published_at TIMESTAMPTZ)""");
                st.execute("CREATE INDEX IF NOT EXISTS outbox_unpublished ON outbox (id) WHERE published_at IS NULL");
                return;
            } catch (SQLException e) {
                if (attempt > 30) throw new RuntimeException(e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { throw new RuntimeException(ie); }
            }
        }
    }

    @Override public void save(Listing l) {
        try (var c = connect()) {
            c.setAutoCommit(false);
            String doc = JSON.writeValueAsString(l);
            try (var ps = c.prepareStatement("""
                    INSERT INTO listings (id, category, title, description, price, km, city, posted_at, doc)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    ON CONFLICT (id) DO UPDATE SET title=EXCLUDED.title, description=EXCLUDED.description,
                      price=EXCLUDED.price, km=EXCLUDED.km, doc=EXCLUDED.doc""")) {
                ps.setString(1, l.id()); ps.setString(2, l.category().name()); ps.setString(3, l.title());
                ps.setString(4, l.description()); ps.setInt(5, l.price());
                if (l.km() == null) ps.setNull(6, Types.INTEGER); else ps.setInt(6, l.km());
                ps.setString(7, l.city()); ps.setTimestamp(8, Timestamp.from(l.postedAt())); ps.setString(9, doc);
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("INSERT INTO outbox (payload) VALUES (?)")) {
                ps.setString(1, doc);
                ps.executeUpdate();
            }
            c.commit();
        } catch (Exception e) { throw new RuntimeException("catalog write failed", e); }
    }

    private long pending() {
        try (var c = connect(); var st = c.createStatement(); var rs = st.executeQuery("SELECT count(*) FROM outbox WHERE published_at IS NULL")) {
            return rs.next() ? rs.getLong(1) : 0;
        } catch (SQLException e) { return -1; }
    }

    /** Polls unpublished events in order and publishes them. SKIP LOCKED lets several instances share the work. */
    private void relayLoop() {
        while (true) {
            try {
                int n = relayOnce();
                if (n == 0) Thread.sleep(100);
            } catch (InterruptedException e) { return; }
            catch (Exception e) { System.err.println("outbox relay error: " + e); try { Thread.sleep(1000); } catch (InterruptedException ie) { return; } }
        }
    }

    int relayOnce() throws Exception {
        try (var c = connect()) {
            c.setAutoCommit(false);
            List<Long> ids = new ArrayList<>();
            try (var ps = c.prepareStatement("SELECT id, payload FROM outbox WHERE published_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED");
                 var rs = ps.executeQuery()) {
                while (rs.next()) {
                    stream.publish(JSON.readValue(rs.getString(2), Listing.class));
                    ids.add(rs.getLong(1));
                }
            }
            for (long id : ids) try (var ps = c.prepareStatement("UPDATE outbox SET published_at = now() WHERE id = ?")) {
                ps.setLong(1, id); ps.executeUpdate();
            }
            c.commit();
            return ids.size();
        }
    }
}
