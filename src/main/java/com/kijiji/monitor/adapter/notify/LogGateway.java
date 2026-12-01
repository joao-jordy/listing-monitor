package com.kijiji.monitor.adapter.notify;

import com.kijiji.monitor.domain.Model.Alert;
import com.kijiji.monitor.port.Ports.Gateway;

/** Stub channel: logs the notification. Real email/push providers plug in behind the same port (T17). */
public final class LogGateway implements Gateway {
    private static final java.util.regex.Pattern CNTRL = java.util.regex.Pattern.compile("\\p{Cntrl}");
    private final double failRate; // demo switch to exercise retry + dead-letter; 0 in normal runs

    public LogGateway(double failRate) { this.failRate = failRate; }

    @Override public void deliver(Alert a) {
        if (failRate > 0 && Math.random() < failRate) throw new IllegalStateException("gateway unavailable (simulated)");
        System.out.println("notify user=" + clean(a.userId()) + " query='" + clean(a.queryName()) + "' listing=" + clean(a.listing().id()));
    }

    /** User-controlled text must not forge log lines: drop CR/LF and other control characters. */
    public static String clean(String s) { return s == null ? "" : CNTRL.matcher(s).replaceAll("?"); }
}
