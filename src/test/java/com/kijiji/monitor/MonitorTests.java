package com.kijiji.monitor;

import com.kijiji.monitor.adapter.lucene.LuceneListingIndex;
import com.kijiji.monitor.adapter.memory.MemoryAdapters.*;
import com.kijiji.monitor.adapter.obs.MicrometerTelemetry;
import com.kijiji.monitor.adapter.parse.RuleQueryParser;
import com.kijiji.monitor.adapter.sim.SampleData;
import com.kijiji.monitor.app.*;
import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.domain.Ranking;
import com.kijiji.monitor.domain.TermGraph;
import com.kijiji.monitor.domain.Text;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class MonitorTests {

    @Test void parserExtractsStructuredCriteria() {
        var c = new RuleQueryParser().parse("used Toyota RAV4 under $15,000 with under 120,000 km near Toronto");
        assertEquals(Category.AUTOS, c.category());
        assertEquals(15000, c.maxPrice());
        assertEquals(120000, c.maxKm());
        assertEquals("Toronto", c.city());
        assertEquals(List.of("toyota", "rav4"), c.keywords());
        var r = new RuleQueryParser().parse("2 bedroom pet friendly apartment near Toronto under $2,800");
        assertEquals(Category.RENTALS, r.category());
        assertEquals(2, r.minBedrooms());
        assertEquals(List.of("pet", "friendly", "apartment"), r.keywords());
    }

    @Test void negationGuardDropsNoPetsListing() {
        var graph = new TermGraph();
        var c = new RuleQueryParser().parse("pet friendly apartment");
        var groups = Ranking.groups(c, Ranking.V3, graph);
        var base = new SampleData(1).seed(1).get(0);
        Listing no = new Listing("x", Category.RENTALS, "1 bedroom apartment", "No pets allowed. Quiet building.", 1500, null,
                "Toronto", 43.65, -79.38, java.time.Instant.now(), 4.5, java.util.Map.of("bedrooms", "1", "pets", "no"));
        Listing yes = new Listing("y", Category.RENTALS, "1 bedroom apartment", "Cats and small dogs welcome.", 1500, null,
                "Toronto", 43.65, -79.38, java.time.Instant.now(), 4.5, java.util.Map.of("bedrooms", "1", "pets", "yes"));
        assertTrue(Ranking.evaluate(no, c, 2.0, Ranking.V3, groups, java.time.Instant.now()).isEmpty());
        assertTrue(Ranking.evaluate(yes, c, 2.0, Ranking.V3, groups, java.time.Instant.now()).isPresent());
        assertNotNull(base);
    }

    @Test void negationAfterTheTermAlsoDropsListing() {
        var seg = Text.segments("Pets are not allowed").get(0);
        assertTrue(Text.negated(seg, seg.indexOf("pet")));
        assertFalse(Text.negated(Text.segments("Pets welcome, no smoking").get(0), 0)); // different segment
        var same = Text.segments("Pets welcome no smoking").get(0);
        assertFalse(Text.negated(same, same.indexOf("pet"))); // "no" is followed by "smoking", not a denial
        var no = Text.segments("Pets not welcome").get(0);
        assertTrue(Text.negated(no, no.indexOf("pet")));
    }

    /** CI ranking gate: V3 must not regress against the baseline on the golden set. */
    @Test void semanticRankerBeatsBaseline() throws Exception {
        var telemetry = new MicrometerTelemetry();
        try (var index = new LuceneListingIndex()) {
            var graph = new TermGraph();
            var sample = new SampleData(42);
            for (var l : sample.seed(1500)) { index.index(l); graph.observe(Text.tokens(l.text()), 1); }
            var queries = new SavedQueryService(new SavedQueriesMem(), new RuleQueryParser(), graph, telemetry);
            var eval = new EvalService(new SearchService(index, graph, telemetry), queries, index, SampleData.golden());
            double[] avg = new double[3], f1 = new double[3];
            for (var m : eval.run()) {
                int i = Integer.parseInt(m.ranker().substring(1)) - 1;
                avg[i] += m.ndcgAt10() / SampleData.golden().size();
                f1[i] += (m.precision() + m.recall() == 0 ? 0 : 2 * m.precision() * m.recall() / (m.precision() + m.recall())) / SampleData.golden().size();
                System.out.printf("%s %-70s hits=%d rel=%d P=%.2f P@10=%.2f R=%.2f nDCG=%.2f%n", m.ranker(), m.query(),
                        m.hits(), m.relevantTotal(), m.precision(), m.precisionAt10(), m.recall(), m.ndcgAt10());
            }
            System.out.printf("avg nDCG@10  V1=%.3f V2=%.3f V3=%.3f%navg F1        V1=%.3f V2=%.3f V3=%.3f%n", avg[0], avg[1], avg[2], f1[0], f1[1], f1[2]);
            assertTrue(avg[2] >= avg[0], "V3 nDCG regressed below baseline");
            assertTrue(f1[2] >= f1[0], "V3 F1 regressed below baseline");
            assertTrue(avg[2] >= 0.5, "V3 nDCG@10 below gate 0.5");
        }
    }

    /** Hexagonal rule: domain, port and app never import adapters or framework libs. */
    @Test void coreDoesNotDependOnAdapters() throws IOException {
        var banned = List.of("com.kijiji.monitor.adapter", "org.apache.lucene", "com.fasterxml", "io.micrometer", "com.sun.net");
        for (String pkg : List.of("domain", "port", "app")) {
            try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/kijiji/monitor/" + pkg))) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList())
                    for (String line : Files.readAllLines(f))
                        if (line.startsWith("import "))
                            for (String b : banned) assertFalse(line.contains(b), f + " imports " + b);
            }
        }
    }

    /** The LLM never blocks saving: the saved search works at once (rules) and is upgraded in the background. */
    @Test void savedSearchIsEnrichedInTheBackgroundAndNeverResurrected() throws Exception {
        var repo = new SavedQueriesMem();
        var rules = new RuleQueryParser();
        var slowLlm = new com.kijiji.monitor.port.Ports.QueryParser() {
            volatile boolean release;
            public Criteria parse(String raw) {
                while (!release) Thread.onSpinWait();
                var c = rules.parse(raw);
                return new Criteria(raw, c.category(), null, 9999, null, null, null, null, null, null, java.util.List.of("llm"));
            }
        };
        try (var exec = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var svc = new SavedQueryService(repo, rules, slowLlm, exec, new TermGraph(), new MicrometerTelemetry());
            var q = svc.save("u1", null, "used Toyota RAV4 under $15,000", "V3");
            assertEquals(15000, svc.list("u1").get(0).criteria().maxPrice(), "usable immediately from rules");
            slowLlm.release = true;
            for (int i = 0; i < 100 && svc.list("u1").get(0).criteria().maxPrice() != 9999; i++) Thread.sleep(50);
            assertEquals(java.util.List.of("llm"), svc.list("u1").get(0).criteria().keywords(), "upgraded by the LLM");

            var q2 = new SavedQueryService(repo, rules, new com.kijiji.monitor.port.Ports.QueryParser() {
                public Criteria parse(String raw) { try { Thread.sleep(300); } catch (InterruptedException e) { } return rules.parse(raw + " extra"); }
            }, exec, new TermGraph(), new MicrometerTelemetry());
            var saved = q2.save("u2", null, "gaming laptop", "V3");
            assertTrue(q2.delete("u2", saved.id()));
            Thread.sleep(800);
            assertTrue(q2.list("u2").isEmpty(), "deleted search must not come back");
            assertNotNull(q);
        }
    }
}
