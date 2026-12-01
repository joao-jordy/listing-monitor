package com.kijiji.monitor.adapter.parse;

import com.kijiji.monitor.domain.Geo;
import com.kijiji.monitor.domain.Model.Category;
import com.kijiji.monitor.domain.Model.Criteria;
import com.kijiji.monitor.domain.Text;
import com.kijiji.monitor.port.Ports.QueryParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline stand-in for the LLM parser: natural language to structured Criteria with regexes.
 * ClaudeQueryParser (same port) is used when ANTHROPIC_API_KEY is set; this is its fallback.
 */
public final class RuleQueryParser implements QueryParser {
    private static final Pattern KM = Pattern.compile("(?:under|below|less than|max)?\\s*([\\d,]+)\\s*k?m\\b|([\\d,]+)\\s*km");
    private static final Pattern KM2 = Pattern.compile("(?:under|below|less than|max)?\\s*\\$?([\\d,]+)\\s*(km|kms|kilometers)");
    private static final Pattern PRICE = Pattern.compile("(?:under|below|less than|max|up to)\\s*\\$?\\s*([\\d,]+)\\s*(k?)");
    private static final Pattern BEDS = Pattern.compile("(\\d)\\s*(?:bed(?:room)?s?|br)\\b");
    private static final Pattern CITY = Pattern.compile("(?:near|in|around)\\s+([a-z]+)");
    private static final Set<String> AUTOS = Set.of("toyota", "honda", "mazda", "ford", "hyundai", "kia", "suv", "sedan",
            "truck", "car", "rav4", "civic", "corolla", "camry", "accord", "tucson", "sportage", "escape", "f-150");
    private static final Set<String> RENT = Set.of("apartment", "condo", "rent", "rental", "bedroom", "studio", "lease");
    private static final Set<String> DROP = Set.of("near", "in", "around", "bedroom", "bed", "br", "bedrooms", "km",
            "kms", "kilometers", "max", "up", "$");

    @Override public Criteria parse(String raw) {
        String s = raw.toLowerCase().trim();
        Integer maxKm = null, maxPrice = null, beds = null;
        Matcher m = KM2.matcher(s);
        if (m.find()) { maxKm = num(m.group(1)); s = s.replace(m.group(), " "); }
        m = PRICE.matcher(s);
        if (m.find()) { maxPrice = num(m.group(1)) * (m.group(2).equals("k") ? 1000 : 1); s = s.replace(m.group(), " "); }
        m = BEDS.matcher(s);
        if (m.find()) { beds = Integer.parseInt(m.group(1)); s = s.replace(m.group(), " "); }
        String city = null;
        m = CITY.matcher(s);
        while (m.find()) {
            if (Geo.find(m.group(1)).isPresent()) { city = Geo.find(m.group(1)).get().name(); s = s.replace(m.group(), " "); break; }
        }
        if (city == null) for (var e : Geo.CITIES.entrySet())
            if (s.contains(e.getKey())) { city = e.getValue().name(); s = s.replace(e.getKey(), " "); }

        List<String> kws = new ArrayList<>();
        for (String t : Text.tokens(s.replace("$", " "))) if (!DROP.contains(t) && !t.matches("\\d{4,}")) kws.add(t);

        Category cat = null;
        if (kws.stream().anyMatch(AUTOS::contains) || maxKm != null) cat = Category.AUTOS;
        else if (kws.stream().anyMatch(RENT::contains) || beds != null) cat = Category.RENTALS;
        else if (!kws.isEmpty()) cat = Category.BUY_SELL;

        var g = Geo.find(city);
        return new Criteria(raw, cat, null, maxPrice, maxKm, beds, city,
                g.map(Geo.City::lat).orElse(null), g.map(Geo.City::lon).orElse(null),
                g.isPresent() ? 50.0 : null, List.copyOf(kws));
    }

    private static int num(String s) { return Integer.parseInt(s.replace(",", "")); }
}
