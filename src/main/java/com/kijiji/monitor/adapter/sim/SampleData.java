package com.kijiji.monitor.adapter.sim;

import com.kijiji.monitor.app.EvalService.Golden;
import com.kijiji.monitor.domain.Geo;
import com.kijiji.monitor.domain.Model.Category;
import com.kijiji.monitor.domain.Model.Listing;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Synthetic Kijiji-like ads. Descriptions vary on purpose: the structured truth (attrs.body, attrs.pets, ...)
 * is sometimes absent from the text, so keyword search misses what a person would call relevant.
 */
public final class SampleData {
    private final Random rnd;
    private final AtomicLong seq = new AtomicLong();

    public SampleData(long seed) { this.rnd = new Random(seed); }

    private <T> T pick(List<T> l) { return l.get(rnd.nextInt(l.size())); }

    private record Car(String make, String model, String body, int basePrice) {}
    private static final List<Car> CARS = List.of(
            new Car("Toyota", "RAV4", "SUV", 34000), new Car("Toyota", "Corolla", "sedan", 24000),
            new Car("Toyota", "Camry", "sedan", 30000), new Car("Honda", "CR-V", "SUV", 35000),
            new Car("Honda", "Civic", "sedan", 25000), new Car("Mazda", "CX-5", "SUV", 33000),
            new Car("Ford", "Escape", "SUV", 31000), new Car("Ford", "F-150", "truck", 45000),
            new Car("Hyundai", "Tucson", "SUV", 32000), new Car("Kia", "Sportage", "SUV", 31000));
    private static final Map<String, List<String>> BODY_TEXT = Map.of(
            "SUV", List.of("Great family SUV, AWD, well maintained.", "Roomy crossover with plenty of cargo space, perfect for families.",
                    "Comfortable seating for five, folding rear seats, tons of room for kids and gear.", "AWD, heated seats, one owner, serviced regularly."),
            "sedan", List.of("Fuel efficient sedan, great commuter.", "Smooth ride, low running costs.", "Clean interior, serviced regularly."),
            "truck", List.of("Tough pickup, towing package.", "Work-ready truck with bed liner."));
    private static final List<String> GTA = List.of("Toronto", "Mississauga", "Brampton", "Markham", "Hamilton");
    private static final List<String> ALL_CITIES = List.of("Toronto", "Toronto", "Mississauga", "Brampton", "Markham",
            "Hamilton", "Ottawa", "Montreal", "Calgary", "Vancouver");
    private static final List<String> PET_YES = List.of("Pet-friendly building.", "Cats and small dogs welcome.",
            "Furry friends welcome, pet deposit applies.", "Animals allowed with approval.");
    private static final List<String> PET_NO = List.of("No pets allowed.", "Strictly no pets, no smoking.", "Pets are not allowed.");
    private static final List<String> PET_UNKNOWN = List.of("Quiet building, close to transit.", "Laundry on site, near shops.",
            "Bright unit, newly painted.", "Utilities included, parking available.");
    private static final List<String> PHONES = List.of("iPhone 12", "iPhone 13", "iPhone 14", "iPhone 15");
    private static final List<String> OTHER = List.of("Leather couch", "Mountain bike", "PS5 console", "Dining table",
            "Standing desk", "Winter tires", "Kids bike", "Air fryer");

    public Listing next(Instant postedAt) {
        double r = rnd.nextDouble();
        return r < 0.40 ? auto(postedAt) : r < 0.80 ? rental(postedAt) : buySell(postedAt);
    }

    public List<Listing> seed(int n) {
        List<Listing> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(next(Instant.now().minus(rnd.nextInt(14 * 24 * 60), ChronoUnit.MINUTES)));
        return out;
    }

    private Listing build(Category cat, String title, String desc, int price, Integer km, String city, Instant at,
                          Map<String, String> attrs) {
        var c = Geo.find(city).orElseThrow();
        return new Listing("L" + seq.incrementAndGet() + "-" + Integer.toHexString(rnd.nextInt(0xfff)), cat, title, desc,
                price, km, city, c.lat() + rnd.nextGaussian() * 0.04, c.lon() + rnd.nextGaussian() * 0.04, at,
                3.5 + rnd.nextDouble() * 1.5, attrs);
    }

    private Listing auto(Instant at) {
        Car car = pick(CARS);
        int year = 2008 + rnd.nextInt(16), age = 2024 - year;
        int km = Math.max(8000, age * 14000 + rnd.nextInt(30000) - 10000);
        int price = Math.max(2500, (int) (car.basePrice * Math.pow(0.88, age)) / 100 * 100 + rnd.nextInt(20) * 100);
        String city = pick(ALL_CITIES);
        String title = year + " " + car.make + " " + car.model + " " + pick(List.of("LE", "SE", "EX", "Sport", "Base"));
        String desc = pick(BODY_TEXT.get(car.body)) + " " + String.format("%,d km.", km) + " " + pick(List.of("Safety certified.", "Winter tires included.", "Clean Carfax."));
        return build(Category.AUTOS, title, desc, price, km, city, at,
                Map.of("make", car.make, "model", car.model, "body", car.body, "year", "" + year));
    }

    private Listing rental(Instant at) {
        int beds = 1 + rnd.nextInt(4);
        String city = pick(ALL_CITIES);
        int base = switch (city) { case "Toronto" -> 1900; case "Vancouver" -> 2000; case "Montreal", "Ottawa" -> 1500; default -> 1700; };
        int price = base + (beds - 1) * 450 + rnd.nextInt(5) * 50;
        double p = rnd.nextDouble();
        String pets, petText;
        if (p < 0.35) { pets = "yes"; petText = pick(PET_YES); }
        else if (p < 0.60) { pets = "no"; petText = pick(PET_NO); }
        else { pets = "unknown"; petText = pick(PET_UNKNOWN); }
        String kind = pick(List.of("apartment", "condo", "suite"));
        String title = beds + " bedroom " + kind + " for rent in " + city;
        return build(Category.RENTALS, title, petText + " Available next month, first and last required.", price, null, city, at,
                Map.of("bedrooms", "" + beds, "pets", pets));
    }

    private Listing buySell(Instant at) {
        double p = rnd.nextDouble();
        String city = pick(ALL_CITIES);
        if (p < 0.35) {
            String model = pick(PHONES);
            int price = 350 + (PHONES.indexOf(model)) * 150 + rnd.nextInt(10) * 10;
            return build(Category.BUY_SELL, model + " " + pick(List.of("128GB", "256GB")),
                    pick(List.of("Excellent condition, unlocked.", "Minor scratches, battery 90%.", "Like new, comes with case.")),
                    price, null, city, at, Map.of("model", model, "type", "phone"));
        } else if (p < 0.60) {
            String gpu = pick(List.of("RTX 4060", "RTX 4070", "RTX 3060"));
            boolean gaming = rnd.nextBoolean();
            String title = gaming ? "Gaming laptop " + gpu : pick(List.of("Dell laptop i5", "MacBook Air M1", "Lenovo ThinkPad"));
            String desc = gaming ? pick(List.of("144Hz screen, great for high fps games.", "Powerful GPU, RGB keyboard, barely used."))
                    : pick(List.of("Great for work and school.", "Light, long battery life."));
            return build(Category.BUY_SELL, title, desc, gaming ? 900 + rnd.nextInt(10) * 100 : 400 + rnd.nextInt(8) * 100,
                    null, city, at, Map.of("type", gaming ? "gaming laptop" : "laptop"));
        }
        return build(Category.BUY_SELL, pick(OTHER), "Selling because moving. Pickup only.", 40 + rnd.nextInt(40) * 10,
                null, city, at, Map.of("type", "other"));
    }

    /** Golden queries with ground truth judged on structured attributes the index never sees. */
    public static List<Golden> golden() {
        return List.of(
                new Golden("used Toyota RAV4 under $15,000 with under 120,000 km near Toronto",
                        l -> l.category() == Category.AUTOS && "RAV4".equals(l.attrs().get("model")) && l.price() <= 15000
                                && l.km() <= 120000 && near(l, "toronto", 50)),
                new Golden("family SUV under $20,000",
                        l -> l.category() == Category.AUTOS && "SUV".equals(l.attrs().get("body")) && l.price() <= 20000),
                new Golden("2 bedroom pet friendly apartment near Toronto under $2,800",
                        l -> l.category() == Category.RENTALS && l.bedrooms() >= 2 && l.price() <= 2800
                                && "yes".equals(l.attrs().get("pets")) && near(l, "toronto", 50)),
                new Golden("iphone 14 under $900",
                        l -> l.category() == Category.BUY_SELL && "iPhone 14".equals(l.attrs().get("model")) && l.price() <= 900),
                new Golden("gaming laptop under $1,200",
                        l -> l.category() == Category.BUY_SELL && "gaming laptop".equals(l.attrs().get("type")) && l.price() <= 1200));
    }

    private static boolean near(Listing l, String city, double km) {
        var c = Geo.find(city).orElseThrow();
        return Geo.km(c.lat(), c.lon(), l.lat(), l.lon()) <= km;
    }
}
