package com.kijiji.monitor;

import com.kijiji.monitor.adapter.memory.MemoryAdapters.AlertQueueMem;
import com.kijiji.monitor.adapter.sim.SampleData;
import com.kijiji.monitor.app.NotificationDispatcher;
import com.kijiji.monitor.domain.Model.Alert;
import com.kijiji.monitor.port.Ports.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NotificationTests {
    /** Counts by metric name. */
    static final class Count implements Telemetry {
        final Map<String, AtomicInteger> m = new ConcurrentHashMap<>();
        @Override public void count(String n, String... t) { m.computeIfAbsent(n, k -> new AtomicInteger()).incrementAndGet(); }
        @Override public void time(String n, long nanos, String... t) {}
        @Override public void gauge(String n, java.util.function.Supplier<Number> v) {}
        int of(String n) { return m.getOrDefault(n, new AtomicInteger()).get(); }
    }

    static final class Capture implements AlertQueue {
        AlertHandler h;
        @Override public void publish(Alert a) {}
        @Override public void subscribe(AlertHandler handler) { h = handler; }
    }

    static Alert alert(String queryId) {
        var l = new SampleData(1).next(Instant.now());
        return new Alert("a-" + queryId, queryId, "q", "u", l, 1.0, "v3", List.of(), Instant.now(), 1);
    }

    @Test void retriesGatewayThenDelivers() throws Exception {
        var t = new Count(); var q = new Capture(); var calls = new AtomicInteger();
        new NotificationDispatcher(q, a -> { if (calls.incrementAndGet() < 3) throw new IllegalStateException("down"); }, t, 3, 1);
        q.h.accept(alert("q1"));
        assertEquals(3, calls.get());
        assertEquals(1, t.of("notifications.delivered"));
        assertEquals(2, t.of("notifications.retried"));
    }

    @Test void exhaustedRetriesRethrowForQueueRedelivery() {
        var t = new Count(); var q = new Capture(); var calls = new AtomicInteger();
        new NotificationDispatcher(q, a -> { calls.incrementAndGet(); throw new IllegalStateException("down"); }, t, 3, 1);
        assertThrows(IllegalStateException.class, () -> q.h.accept(alert("q1")));
        assertEquals(3, calls.get());
        assertEquals(0, t.of("notifications.delivered"));
    }

    @Test void redeliveryAfterSuccessSendsOnce() throws Exception {
        var t = new Count(); var q = new Capture(); var calls = new AtomicInteger();
        new NotificationDispatcher(q, a -> calls.incrementAndGet(), t, 3, 1);
        var a = alert("q1");
        q.h.accept(a); q.h.accept(a);
        assertEquals(1, calls.get());
        assertEquals(1, t.of("notifications.duplicate"));
    }

    @Test void failedAlertCanBeRedeliveredLater() throws Exception {
        var t = new Count(); var q = new Capture(); var fail = new AtomicInteger(1); var sent = new AtomicInteger();
        new NotificationDispatcher(q, a -> { if (fail.get() == 1) throw new IllegalStateException("down"); sent.incrementAndGet(); }, t, 1, 1);
        var a = alert("q1");
        assertThrows(IllegalStateException.class, () -> q.h.accept(a));
        fail.set(0);
        q.h.accept(a); // claim was released on failure, so the queue's redelivery goes through
        assertEquals(1, sent.get());
    }

    @Test void concurrentTwinsSendOnce() throws Exception {
        var t = new Count(); var q = new Capture(); var sent = new AtomicInteger(); var gate = new CountDownLatch(1);
        new NotificationDispatcher(q, a -> { try { gate.await(); } catch (InterruptedException e) {} sent.incrementAndGet(); }, t, 1, 1);
        var a = alert("q1");
        try (var ex = Executors.newFixedThreadPool(2)) {
            var f1 = ex.submit(() -> { q.h.accept(a); return null; });
            Thread.sleep(100); // f1 holds the claim inside the gateway call
            var f2 = ex.submit(() -> { q.h.accept(a); return null; });
            f2.get(); gate.countDown(); f1.get();
        }
        assertEquals(1, sent.get());
        assertEquals(1, t.of("notifications.duplicate"));
    }

    @Test void memoryQueueDeadLettersWhenHandlerAlwaysFails() throws Exception {
        var t = new Count();
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) {
            var q = new AlertQueueMem(ex, t);
            q.subscribe(a -> { throw new IllegalStateException("down"); });
            q.publish(alert("q1"));
            for (int i = 0; i < 50 && t.of("notifications.dead") == 0; i++) Thread.sleep(100);
        }
        assertEquals(1, t.of("notifications.dead"));
    }

    @Test void logGatewayStripsControlCharacters() {
        assertEquals("a?b?c", com.kijiji.monitor.adapter.notify.LogGateway.clean("a\nb\rc"));
    }
}
