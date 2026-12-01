package com.kijiji.monitor.domain;

import java.util.Map;
import java.util.Optional;

public final class Geo {
    private Geo() {}

    public record City(String name, double lat, double lon) {}

    public static final Map<String, City> CITIES = Map.of(
            "toronto", new City("Toronto", 43.65, -79.38),
            "mississauga", new City("Mississauga", 43.59, -79.64),
            "brampton", new City("Brampton", 43.73, -79.76),
            "markham", new City("Markham", 43.86, -79.34),
            "hamilton", new City("Hamilton", 43.26, -79.87),
            "ottawa", new City("Ottawa", 45.42, -75.70),
            "montreal", new City("Montreal", 45.50, -73.57),
            "calgary", new City("Calgary", 51.05, -114.07),
            "vancouver", new City("Vancouver", 49.28, -123.12));

    public static Optional<City> find(String name) {
        return Optional.ofNullable(name).map(n -> CITIES.get(n.toLowerCase()));
    }

    public static double km(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLon / 2), 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
