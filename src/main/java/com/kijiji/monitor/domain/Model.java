package com.kijiji.monitor.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Core value types. Pure Java: no framework imports allowed in this package. */
public final class Model {
    private Model() {}

    public enum Category { AUTOS, RENTALS, BUY_SELL }

    public record Listing(String id, Category category, String title, String description, int price, Integer km,
                          String city, double lat, double lon, Instant postedAt, double sellerRating,
                          Map<String, String> attrs) {
        public String text() { return title + ". " + description; }
        public int bedrooms() { return Integer.parseInt(attrs.getOrDefault("bedrooms", "0")); }
    }

    /** Structured form of a user search: hard filters plus keywords that feed ranking. */
    public record Criteria(String raw, Category category, Integer minPrice, Integer maxPrice, Integer maxKm,
                           Integer minBedrooms, String city, Double lat, Double lon, Double radiusKm,
                           List<String> keywords) {
        /** Hard filters only. Never ranking. */
        public boolean accepts(Listing l) {
            if (category != null && l.category() != category) return false;
            if (minPrice != null && l.price() < minPrice) return false;
            if (maxPrice != null && l.price() > maxPrice) return false;
            if (maxKm != null && (l.km() == null || l.km() > maxKm)) return false;
            if (minBedrooms != null && l.bedrooms() < minBedrooms) return false;
            if (lat != null && lon != null && radiusKm != null
                    && Geo.km(lat, lon, l.lat(), l.lon()) > radiusKm) return false;
            return true;
        }
    }

    public record SavedQuery(String id, String userId, String name, String raw, Criteria criteria,
                             String rankerId, Instant createdAt, boolean active) {}

    public record Alert(String id, String queryId, String queryName, String userId, Listing listing, double score,
                        String rankerId, List<String> reasons, Instant createdAt, long latencyMs) {}

    public record Hit(Listing listing, double score, List<String> reasons) {}

    /** One query keyword with its expansion terms (term to weight). */
    public record TermGroup(String keyword, Map<String, Double> terms) {}

    public record Candidate(Listing listing, double bm25) {}
}
