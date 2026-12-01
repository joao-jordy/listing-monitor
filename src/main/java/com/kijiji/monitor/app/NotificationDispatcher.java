package com.kijiji.monitor.app;

import com.kijiji.monitor.domain.Model.Alert;
import com.kijiji.monitor.port.Ports.AlertQueue;
import com.kijiji.monitor.port.Ports.Gateway;
import com.kijiji.monitor.port.Ports.Telemetry;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consumes the alert queue and hands each alert to the gateway at most once per (query, listing).
 * - Duplicates: the queue is at-least-once, so a key is CLAIMED before sending. A redelivery (or a concurrent twin)
 *   of a delivered or in-flight alert is acknowledged without a second send.
 * - Retries: a failing gateway call is retried here with backoff; if every attempt fails the claim is released and the
 *   exception is rethrown so the queue redelivers, and eventually dead-letters.
 */
public final class NotificationDispatcher {
    private final Gateway gateway;
    private final Telemetry telemetry;
    private final int maxAttempts;
    private final long backoffMs;
    // ponytail: in-memory key sets, one dispatcher instance. Durable key store when it scales out.
    private final Set<String> delivered = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public NotificationDispatcher(AlertQueue queue, Gateway gateway, Telemetry telemetry, int maxAttempts, long backoffMs) {
        this.gateway = gateway; this.telemetry = telemetry; this.maxAttempts = Math.max(1, maxAttempts); this.backoffMs = backoffMs;
        queue.subscribe(this::handle);
    }

    void handle(Alert a) throws Exception {
        String key = a.queryId() + "|" + a.listing().id();
        if (delivered.contains(key) || !inFlight.add(key)) { telemetry.count("notifications.duplicate"); return; }
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    gateway.deliver(a);
                    delivered.add(key);
                    telemetry.count("notifications.delivered");
                    return;
                } catch (Exception e) {
                    telemetry.count("notifications.failed");
                    if (attempt >= maxAttempts) throw e; // queue takes over: redelivery, then dead letter
                    telemetry.count("notifications.retried");
                    Thread.sleep(backoffMs * (1L << (attempt - 1)));
                }
            }
        } finally {
            inFlight.remove(key);
        }
    }
}
