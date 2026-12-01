package com.kijiji.monitor;

import com.kijiji.monitor.adapter.http.WebServer;
import com.kijiji.monitor.adapter.lucene.LuceneListingIndex;
import com.kijiji.monitor.adapter.memory.MemoryAdapters.*;
import com.kijiji.monitor.adapter.obs.MicrometerTelemetry;
import com.kijiji.monitor.adapter.parse.RuleQueryParser;
import com.kijiji.monitor.adapter.sim.SampleData;
import com.kijiji.monitor.app.*;
import com.kijiji.monitor.domain.Text;
import com.kijiji.monitor.domain.TermGraph;

import java.time.Instant;
import java.util.concurrent.Executors;

/** Composition root: the only place that knows which adapter plugs into which port. */
public final class Main {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        int seed = Integer.parseInt(System.getenv().getOrDefault("SEED_LISTINGS", "1500"));
        int feedSeconds = Integer.parseInt(System.getenv().getOrDefault("FEED_INTERVAL_SECONDS", "3"));

        var vthreads = Executors.newVirtualThreadPerTaskExecutor();
        var telemetry = new MicrometerTelemetry();
        var index = new LuceneListingIndex();
        var graph = new TermGraph();
        var env = System.getenv();
        var project = env.getOrDefault("GCP_PROJECT", "demo-project");
        // Adapter switches: same ports, memory or floci-backed GCP implementations.
        com.kijiji.monitor.port.Ports.SavedQueries queries = "gcp".equals(env.get("STORE_ADAPTER"))
                ? new com.kijiji.monitor.adapter.gcp.GcpAdapters.FirestoreSavedQueries(project, env.get("FIRESTORE_EMULATOR_HOST"))
                : new SavedQueriesMem();
        var alerts = new AlertsMem();
        com.kijiji.monitor.port.Ports.ListingStream stream = "gcp".equals(env.get("STREAM_ADAPTER"))
                ? new com.kijiji.monitor.adapter.gcp.GcpAdapters.PubSubStream(project, env.get("PUBSUB_EMULATOR_HOST"))
                : new StreamMem(vthreads);
        System.out.println("adapters: stream=" + stream.getClass().getSimpleName() + " store=" + queries.getClass().getSimpleName());
        var sample = new SampleData(42);
        com.kijiji.monitor.port.Ports.ListingCatalog catalog = "sql".equals(env.get("CATALOG_ADAPTER"))
                ? new com.kijiji.monitor.adapter.sql.SqlCatalog(env.get("JDBC_URL"), env.getOrDefault("JDBC_USER", "app"),
                        env.getOrDefault("JDBC_PASSWORD", "app"), stream, telemetry)
                : new CatalogDirect(stream);
        System.out.println("catalog=" + catalog.getClass().getSimpleName());

        // Seed the corpus: index it and let the term graph learn from listing text.
        for (var l : sample.seed(seed)) {
            index.index(l);
            graph.observe(Text.tokens(l.text()), 1);
        }
        telemetry.gauge("index.size", index::size);
        telemetry.gauge("termgraph.nodes", graph::nodes);

        // PARSER=rules|claude|gemini; default auto: Gemini first (GEMINI_PRIMARY=false for Claude first), rules last.
        com.kijiji.monitor.port.Ports.QueryParser rules = new RuleQueryParser();
        com.kijiji.monitor.port.Ports.QueryParser queryParser = rules;
        String choice = env.getOrDefault("PARSER", "auto");
        int budget = Integer.parseInt(env.getOrDefault("PARSER_DAILY_BUDGET", "1000"));
        boolean hasClaude = env.get("ANTHROPIC_API_KEY") != null && !env.get("ANTHROPIC_API_KEY").isBlank();
        boolean hasGemini = env.get("GEMINI_API_KEY") != null && !env.get("GEMINI_API_KEY").isBlank();
        // Chain order: GEMINI_PRIMARY (default true) puts Gemini first, Claude as failover; false reverses. Rules always last.
        boolean geminiFirst = Boolean.parseBoolean(env.getOrDefault("GEMINI_PRIMARY", "true"));
        boolean useGemini = (choice.equals("gemini") || choice.equals("auto")) && hasGemini;
        boolean useClaude = (choice.equals("claude") || choice.equals("auto")) && hasClaude;
        java.util.function.UnaryOperator<com.kijiji.monitor.port.Ports.QueryParser> gemini = next -> !useGemini ? next
                : new com.kijiji.monitor.adapter.parse.GeminiQueryParser(
                        env.getOrDefault("GEMINI_BASE_URL", "https://generativelanguage.googleapis.com"), env.get("GEMINI_API_KEY"),
                        modelOr(env.get("GEMINI_MODEL"), "gemini-3.8-flash"), budget, next, telemetry);
        java.util.function.UnaryOperator<com.kijiji.monitor.port.Ports.QueryParser> claude = next -> !useClaude ? next
                : new com.kijiji.monitor.adapter.parse.ClaudeQueryParser(
                        env.getOrDefault("ANTHROPIC_BASE_URL", "https://api.anthropic.com"), env.get("ANTHROPIC_API_KEY"),
                        modelOr(env.get("CLAUDE_MODEL"), "claude-haiku-5-5"), budget, next, telemetry);
        queryParser = geminiFirst ? gemini.apply(claude.apply(rules)) : claude.apply(gemini.apply(rules));
        System.out.println("query parser: search=RuleQueryParser, saved-search enrichment=" + (queryParser == rules ? "none" : queryParser.getClass().getSimpleName()));
        var savedService = new SavedQueryService(queries, rules, queryParser == rules ? null : queryParser, vthreads, graph, telemetry);
        var searchService = new SearchService(index, graph, telemetry);
        var evalService = new EvalService(searchService, savedService, index, SampleData.golden());

        // Web adapter doubles as notifier (SSE); built first so MatchService can take it.
        var holder = new WebServer[1];
        // Alert path: SSE toast stays on the fast path; the durable queue feeds the gateway dispatcher (retry + dedupe).
        com.kijiji.monitor.port.Ports.AlertQueue alertQueue = "gcp".equals(env.get("QUEUE_ADAPTER"))
                ? new com.kijiji.monitor.adapter.gcp.GcpAdapters.PubSubAlertQueue(project, env.get("PUBSUB_EMULATOR_HOST"), telemetry)
                : new AlertQueueMem(vthreads, telemetry);
        new NotificationDispatcher(alertQueue,
                new com.kijiji.monitor.adapter.notify.LogGateway(Double.parseDouble(env.getOrDefault("GATEWAY_FAIL_RATE", "0"))),
                telemetry, Integer.parseInt(env.getOrDefault("GATEWAY_MAX_ATTEMPTS", "3")),
                Long.parseLong(env.getOrDefault("GATEWAY_BACKOFF_MS", "200")));
        var notifier = (com.kijiji.monitor.port.Ports.Notifier) a -> {
            holder[0].notifier().notify(a);
            try { alertQueue.publish(a); telemetry.count("notifications.published"); }
            catch (RuntimeException e) { telemetry.count("notifications.publish_errors"); } // a queue outage must not break matching
        };
        var match = new MatchService(index, queries, alerts, notifier, stream, catalog, graph, telemetry, vthreads);
        holder[0] = new WebServer(searchService, savedService, match, evalService, alerts, index, telemetry, sample);
        holder[0].start(port);
        // Warm the JIT and caches off the request path: the first eval after a cold start is the slowest call in the system.
        Thread.ofVirtual().name("warmup").start(evalService::run);

        if (feedSeconds > 0) Thread.ofVirtual().name("feed").start(() -> {
            while (true) {
                try { Thread.sleep(feedSeconds * 1000L); } catch (InterruptedException e) { return; }
                match.submit(sample.next(Instant.now()));
            }
        });
    }

    private static String modelOr(String v, String def) { return v == null || v.isBlank() ? def : v; }
}
