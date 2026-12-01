package com.kijiji.monitor.adapter.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.kijiji.monitor.port.Ports.QueryParser;
import com.kijiji.monitor.port.Ports.Telemetry;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Gemini API (generateContent) with structured output: responseMimeType application/json plus a responseSchema.
 * GCP-native alternative to Claude for teams already on Google Cloud. For Vertex AI, point baseUrl at the regional
 * Vertex endpoint and swap the key header for an ADC bearer token (not implemented here).
 */
public final class GeminiQueryParser extends LlmQueryParser {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String baseUrl, apiKey, model;

    public GeminiQueryParser(String baseUrl, String apiKey, String model, int dailyBudget, QueryParser fallback, Telemetry telemetry) {
        super("gemini", dailyBudget, fallback, telemetry);
        this.baseUrl = baseUrl; this.apiKey = apiKey; this.model = model;
    }

    @Override protected JsonNode callModel(String raw) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(baseUrl + "/v1beta/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(60))
                .header("x-goog-api-key", apiKey).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body(raw)))).build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
        String text = JSON.readTree(res.body()).path("candidates").path(0).path("content").path("parts").path(0).path("text").asText(null);
        if (text == null) throw new IllegalStateException("no text part in response");
        return JSON.readTree(text);
    }

    static Object body(String raw) {
        var schema = JSON.createObjectNode().put("type", "OBJECT");
        var props = schema.putObject("properties");
        var cat = props.putObject("category").put("type", "STRING").put("format", "enum");
        cat.putArray("enum").add("AUTOS").add("RENTALS").add("BUY_SELL");
        props.putObject("maxPrice").put("type", "INTEGER").put("description", "maximum price in CAD");
        props.putObject("minPrice").put("type", "INTEGER");
        props.putObject("maxKm").put("type", "INTEGER").put("description", "maximum odometer km (vehicles)");
        props.putObject("minBedrooms").put("type", "INTEGER");
        props.putObject("city").put("type", "STRING").put("description", "city named by the user, e.g. Toronto");
        props.putObject("radiusKm").put("type", "NUMBER");
        props.putObject("keywords").put("type", "ARRAY").putObject("items").put("type", "STRING");
        schema.putArray("required").add("keywords");
        var root = JSON.createObjectNode();
        root.putObject("systemInstruction").putArray("parts").addObject().put("text", SYSTEM);
        var content = root.putArray("contents").addObject().put("role", "user");
        content.putArray("parts").addObject().put("text", raw);
        var gen = root.putObject("generationConfig");
        gen.put("responseMimeType", "application/json").put("maxOutputTokens", 1024);
        // Thinking tokens made live calls take 4 to 35 s and could truncate the JSON; parsing needs no reasoning.
        gen.putObject("thinkingConfig").put("thinkingBudget", 0);
        gen.set("responseSchema", schema);
        return root;
    }
}
