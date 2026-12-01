package com.kijiji.monitor.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Shared tokenizer for the term graph and the semantic scorer (not the Lucene analyzer). */
public final class Text {
    private Text() {}

    public static final Set<String> STOP = Set.of("a", "an", "the", "and", "or", "of", "in", "on", "at", "to", "for",
            "with", "is", "are", "it", "this", "that", "from", "by", "as", "be", "has", "have", "we", "you", "your",
            "used", "under", "over", "near", "less", "than", "more", "below", "above", "around", "good", "great",
            "very", "well", "will", "can", "all", "new", "available", "contact", "message", "please", "looking");
    static final Set<String> NEGATORS = Set.of("no", "not", "without", "never", "none", "nt");
    /** Words that, right after a negator, deny the term before it: "pets are not allowed". */
    static final Set<String> DENIALS = Set.of("allowed", "permitted", "accepted", "welcome", "ok", "okay");

    /** Lowercase, split, crude singularisation: "pets" becomes "pet". */
    public static String norm(String token) {
        String t = token.toLowerCase();
        if (t.length() > 4 && t.endsWith("ies")) return t.substring(0, t.length() - 3) + "y";
        if (t.length() > 3 && t.endsWith("s") && !t.endsWith("ss")) t = t.substring(0, t.length() - 1);
        return t;
    }

    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String t : text.toLowerCase().split("[^\\p{L}\\p{N}]+")) {
            if (t.isEmpty()) continue;
            String n = norm(t);
            if (!STOP.contains(n)) out.add(n);
        }
        return out;
    }

    /** Sentence-ish segments, keeping stop words so negators survive. */
    public static List<List<String>> segments(String text) {
        List<List<String>> out = new ArrayList<>();
        for (String seg : text.toLowerCase().replace("n't", " nt").split("[.!?;:,\\n]+")) {
            List<String> toks = new ArrayList<>();
            for (String t : seg.split("[^\\p{L}\\p{N}]+")) if (!t.isEmpty()) toks.add(norm(t));
            if (!toks.isEmpty()) out.add(toks);
        }
        return out;
    }

    /**
     * True when the term at index i is negated in its segment: a negator within 3 tokens before it ("no pets"), or a
     * negator within 3 tokens after it that is followed by a denial word ("pets are not allowed").
     */
    public static boolean negated(List<String> segment, int i) {
        for (int j = Math.max(0, i - 3); j < i; j++) if (NEGATORS.contains(segment.get(j))) return true;
        for (int j = i + 1; j <= Math.min(segment.size() - 2, i + 3); j++)
            if (NEGATORS.contains(segment.get(j)) && DENIALS.contains(segment.get(j + 1))) return true;
        return false;
    }
}
