package com.kijiji.monitor.adapter.lucene;

import com.kijiji.monitor.domain.Model.*;
import com.kijiji.monitor.port.Ports.ListingIndex;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.*;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.*;
import org.apache.lucene.store.ByteBuffersDirectory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory Lucene index: BM25 text relevance plus point-field hard filters. */
public final class LuceneListingIndex implements ListingIndex, AutoCloseable {
    private final Analyzer analyzer = new EnglishAnalyzer();
    private final IndexWriter writer;
    private final SearcherManager searchers;
    private final Map<String, Listing> store = new ConcurrentHashMap<>();

    public LuceneListingIndex() {
        try {
            var cfg = new IndexWriterConfig(analyzer);
            cfg.setSimilarity(new org.apache.lucene.search.similarities.BM25Similarity());
            writer = new IndexWriter(new ByteBuffersDirectory(), cfg);
            searchers = new SearcherManager(writer, null);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    @Override public void index(Listing l) {
        var d = new Document();
        d.add(new StringField("id", l.id(), Field.Store.YES));
        d.add(new StringField("category", l.category().name(), Field.Store.NO));
        d.add(new TextField("text", l.text(), Field.Store.NO));
        d.add(new IntPoint("price", l.price()));
        d.add(new IntPoint("bedrooms", l.bedrooms()));
        d.add(new IntPoint("km", l.km() == null ? Integer.MAX_VALUE : l.km()));
        try {
            writer.updateDocument(new Term("id", l.id()), d);
            store.put(l.id(), l);
            searchers.maybeRefreshBlocking();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    @Override public List<Candidate> candidates(Criteria c, List<TermGroup> groups, boolean requireLexical, String onlyId) {
        var q = new BooleanQuery.Builder();
        if (onlyId != null) q.add(new TermQuery(new Term("id", onlyId)), BooleanClause.Occur.FILTER);
        if (c.category() != null) q.add(new TermQuery(new Term("category", c.category().name())), BooleanClause.Occur.FILTER);
        if (c.minPrice() != null || c.maxPrice() != null)
            q.add(IntPoint.newRangeQuery("price", c.minPrice() == null ? 0 : c.minPrice(),
                    c.maxPrice() == null ? Integer.MAX_VALUE : c.maxPrice()), BooleanClause.Occur.FILTER);
        if (c.maxKm() != null) q.add(IntPoint.newRangeQuery("km", 0, c.maxKm()), BooleanClause.Occur.FILTER);
        if (c.minBedrooms() != null) q.add(IntPoint.newRangeQuery("bedrooms", c.minBedrooms(), Integer.MAX_VALUE), BooleanClause.Occur.FILTER);
        if (c.category() == null && onlyId == null && groups.isEmpty()) q.add(new MatchAllDocsQuery(), BooleanClause.Occur.FILTER);
        for (TermGroup g : groups) {
            var group = new BooleanQuery.Builder();
            for (var t : g.terms().entrySet())
                for (String tok : analyze(t.getKey()))
                    group.add(new BoostQuery(new TermQuery(new Term("text", tok)), t.getValue().floatValue()), BooleanClause.Occur.SHOULD);
            q.add(group.build(), requireLexical ? BooleanClause.Occur.MUST : BooleanClause.Occur.SHOULD);
        }
        try {
            IndexSearcher s = searchers.acquire();
            try {
                var q2 = q.build();
                if (q2.clauses().isEmpty()) return List.of();
                var top = s.search(q2, 5000);
                List<Candidate> out = new ArrayList<>();
                var stored = s.storedFields();
                for (ScoreDoc sd : top.scoreDocs) {
                    String id = stored.document(sd.doc).get("id");
                    Listing l = store.get(id);
                    if (l != null) out.add(new Candidate(l, sd.score));
                }
                return out;
            } finally { searchers.release(s); }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    @Override public int size() { return store.size(); }

    @Override public List<Listing> latest(int n) {
        return store.values().stream()
                .sorted(Comparator.comparing(Listing::postedAt).reversed())
                .limit(n).toList();
    }

    private List<String> analyze(String term) {
        List<String> out = new ArrayList<>();
        try (var ts = analyzer.tokenStream("text", term)) {
            var attr = ts.addAttribute(CharTermAttribute.class);
            ts.reset();
            while (ts.incrementToken()) out.add(attr.toString());
            ts.end();
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return out;
    }

    @Override public void close() throws IOException { searchers.close(); writer.close(); }
}
