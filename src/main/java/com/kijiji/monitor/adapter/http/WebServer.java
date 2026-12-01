package com.kijiji.monitor.adapter.http;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kijiji.monitor.adapter.obs.MicrometerTelemetry;
import com.kijiji.monitor.app.*;
import com.kijiji.monitor.domain.Geo;
import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.port.Ports.Alerts;
import com.kijiji.monitor.port.Ports.ListingIndex;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Inbound HTTP adapter: JDK HttpServer on virtual threads, JSON in and out, SSE for live alerts. */
public final class WebServer {
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final SearchService search;
    private final SavedQueryService saved;
    private final MatchService match;
    private final EvalService eval;
    private final Alerts alerts;
    private final ListingIndex index;
    private final MicrometerTelemetry telemetry;
    private final com.kijiji.monitor.adapter.sim.SampleData sample;
    private final Map<String, List<BlockingQueue<Alert>>> streams = new ConcurrentHashMap<>();

    public WebServer(SearchService search, SavedQueryService saved, MatchService match, EvalService eval, Alerts alerts,
                     ListingIndex index, MicrometerTelemetry telemetry, com.kijiji.monitor.adapter.sim.SampleData sample) {
        this.search = search; this.saved = saved; this.match = match; this.eval = eval; this.alerts = alerts;
        this.index = index; this.telemetry = telemetry; this.sample = sample;
        telemetry.gauge("sse.streams.open", () -> streams.values().stream().mapToInt(List::size).sum());
    }

    /** Notifier port implementation: pushes to open SSE streams of that user and logs the simulated push/email. */
    public com.kijiji.monitor.port.Ports.Notifier notifier() {
        return a -> {
            System.out.printf("{\"event\":\"alert\",\"user\":\"%s\",\"query\":\"%s\",\"listing\":\"%s\",\"score\":%.2f,\"latencyMs\":%d,\"channels\":[\"in-app\",\"push(sim)\",\"email(sim)\"]}%n",
                    a.userId(), a.queryName().replace("\"", "'"), a.listing().id(), a.score(), a.latencyMs());
            streams.getOrDefault(a.userId(), List.of()).forEach(q -> q.offer(a));
        };
    }

    public void start(int port) throws IOException {
        var server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ex -> safe(ex, this::route));
        server.start();
        System.out.println("listening on :" + port);
    }

    private interface Handler { void handle(HttpExchange ex) throws Exception; }

    private static final java.util.Set<String> KNOWN_ROUTES = java.util.Set.of("/metrics", "/health", "/api/rankers", "/api/parse",
            "/api/search", "/api/saved", "/api/alerts", "/api/listings", "/api/simulate", "/api/eval", "/api/compare", "/api/stream");
    private static final java.util.Set<String> KNOWN_METHODS = java.util.Set.of("GET", "POST", "DELETE");

    /** Metric label for a request. Bounded set: callers cannot create new label values by requesting random paths. */
    static String routeOf(String method, String path) {
        if (path.startsWith("/api/saved/")) return "/api/saved/{id}";
        if (KNOWN_ROUTES.contains(path)) return path;
        return path.startsWith("/api/") ? "/api/other" : "/static";
    }

    static String methodOf(String method) { return KNOWN_METHODS.contains(method) ? method : "OTHER"; }

    private void safe(HttpExchange ex, Handler h) {
        long t0 = System.nanoTime();
        String route = routeOf(ex.getRequestMethod(), ex.getRequestURI().getPath());
        try { h.handle(ex); }
        catch (IllegalArgumentException e) { send(ex, 400, Map.of("error", String.valueOf(e.getMessage()))); }
        catch (Exception e) {
            String id = java.util.UUID.randomUUID().toString().substring(0, 8); // details stay in the server log
            System.err.println("error " + id + " " + ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + ": " + e);
            send(ex, 500, Map.of("error", "internal error", "correlationId", id));
        }
        finally {
            // SSE streams are long-lived: tracked by the sse.streams.open gauge, not as request latency.
            if (!route.equals("/api/stream")) {
                int code = ex.getResponseCode();
                telemetry.time("http.server.requests", System.nanoTime() - t0, "route", route, "method", methodOf(ex.getRequestMethod()),
                        "status", code <= 0 ? "none" : (code / 100) + "xx");
            }
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws Exception {
        String path = ex.getRequestURI().getPath(), method = ex.getRequestMethod();
        Map<String, String> q = query(ex);
        // DEMO IDENTITY: the user comes from a query parameter so the UI can switch personas. Production takes the
        // user from the platform session or token (Identity context, conformist) and ignores this parameter.
        String user = q.getOrDefault("user", "demo");
        switch (method + " " + path) {
            case "GET /metrics" -> sendRaw(ex, 200, "text/plain; version=0.0.4", telemetry.scrape().getBytes(StandardCharsets.UTF_8));
            case "GET /health" -> send(ex, 200, Map.of("status", "UP", "listings", index.size()));
            case "GET /api/rankers" -> send(ex, 200, Ranking.ALL.values());
            case "GET /api/parse" -> send(ex, 200, saved.parse(q.getOrDefault("q", "")));
            case "GET /api/search" -> {
                Criteria c = saved.parse(q.getOrDefault("q", ""));
                var r = Ranking.byId(q.get("ranker"));
                long t0 = System.nanoTime();
                var res = search.cachedSearch(c, r, Integer.parseInt(q.getOrDefault("k", "24")));
                send(ex, 200, Map.of("criteria", c, "total", res.total(), "hits", res.hits(),
                        "tookMs", (System.nanoTime() - t0) / 1_000_000.0, "ranker", r.id()));
            }
            case "GET /api/saved" -> send(ex, 200, saved.list(user));
            case "POST /api/saved" -> {
                JsonNode b = body(ex);
                send(ex, 201, saved.save(user, b.path("name").asText(""), b.path("q").asText(), b.path("ranker").asText("V3")));
            }
            case "GET /api/alerts" -> send(ex, 200, alerts.byUser(user, 50));
            case "POST /api/listings" -> {
                JsonNode b = body(ex);
                String city = b.path("city").asText("Toronto");
                var g = Geo.find(city).orElseThrow(() -> new IllegalArgumentException("unknown city " + city));
                var cat = Category.valueOf(b.path("category").asText("AUTOS"));
                Integer km = b.hasNonNull("km") ? b.get("km").asInt() : null;
                Map<String, String> attrs = new HashMap<>();
                b.path("attrs").fields().forEachRemaining(e -> attrs.put(e.getKey(), e.getValue().asText()));
                var l = new Listing("U" + System.nanoTime(), cat, b.path("title").asText(), b.path("description").asText(),
                        b.path("price").asInt(), km, g.name(), g.lat(), g.lon(), Instant.now(), 4.5, attrs);
                match.submit(l);
                send(ex, 202, Map.of("id", l.id()));
            }
            case "POST /api/simulate" -> {
                int n = Integer.parseInt(q.getOrDefault("n", "10"));
                for (int i = 0; i < n; i++) match.submit(sample.next(Instant.now()));
                send(ex, 202, Map.of("published", n));
            }
            case "GET /api/eval" -> send(ex, 200, Map.of("metrics", eval.run(), "golden", eval.golden().stream().map(EvalService.Golden::query).toList()));
            case "GET /api/compare" -> send(ex, 200, eval.compare(q.getOrDefault("q", ""), q.getOrDefault("a", "V1"),
                    q.getOrDefault("b", "V3"), Integer.parseInt(q.getOrDefault("k", "12"))));
            case "GET /api/stream" -> stream(ex, user);
            default -> {
                if (method.equals("DELETE") && path.startsWith("/api/saved/")) {
                    boolean ok = saved.delete(user, path.substring("/api/saved/".length()));
                    send(ex, ok ? 200 : 404, Map.of("deleted", ok));
                } else if (method.equals("GET")) staticFile(ex, path);
                else send(ex, 404, Map.of("error", "not found"));
            }
        }
    }

    private void stream(HttpExchange ex, String user) throws Exception {
        ex.getResponseHeaders().add("Content-Type", "text/event-stream");
        ex.getResponseHeaders().add("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, 0);
        BlockingQueue<Alert> queue = new LinkedBlockingQueue<>();
        streams.computeIfAbsent(user, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(queue);
        try (var out = ex.getResponseBody()) {
            while (true) {
                Alert a = queue.poll(15, TimeUnit.SECONDS);
                out.write((a == null ? ": ping\n\n" : "event: alert\ndata: " + json.writeValueAsString(a) + "\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException disconnected) {
            streams.get(user).remove(queue);
        }
    }

    private void staticFile(HttpExchange ex, String path) throws IOException {
        String name = path.equals("/") ? "index.html" : path.substring(1);
        if (name.contains("..")) { send(ex, 400, Map.of("error", "bad path")); return; }
        try (InputStream in = WebServer.class.getResourceAsStream("/web/" + name)) {
            if (in == null) { send(ex, 404, Map.of("error", "not found")); return; }
            String type = name.endsWith(".html") ? "text/html" : name.endsWith(".css") ? "text/css"
                    : name.endsWith(".js") ? "application/javascript" : "application/octet-stream";
            sendRaw(ex, 200, type + "; charset=utf-8", in.readAllBytes());
        }
    }

    private JsonNode body(HttpExchange ex) throws IOException { return json.readTree(ex.getRequestBody()); }

    private void send(HttpExchange ex, int code, Object body) {
        try { sendRaw(ex, code, "application/json", json.writeValueAsBytes(body)); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private void sendRaw(HttpExchange ex, int code, String type, byte[] bytes) throws IOException {
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0) m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8),
                    URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }
}
