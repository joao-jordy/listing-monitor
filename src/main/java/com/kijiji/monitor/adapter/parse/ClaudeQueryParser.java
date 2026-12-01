package com.kijiji.monitor.adapter.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.kijiji.monitor.port.Ports.QueryParser;
import com.kijiji.monitor.port.Ports.Telemetry;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Anthropic Messages API: Claude is forced to answer through one tool whose input schema is the search-intent shape. */
public final class ClaudeQueryParser extends LlmQueryParser {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String baseUrl, apiKey, model;

    public ClaudeQueryParser(String baseUrl, String apiKey, String model, int dailyBudget, QueryParser fallback, Telemetry telemetry) {
        super("claude", dailyBudget, fallback, telemetry);
        this.baseUrl = baseUrl; this.apiKey = apiKey; this.model = model;
    }

    @Override protected JsonNode callModel(String raw) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages"))
                .timeout(Duration.ofSeconds(60))
                .header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body(model, raw)))).build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
        for (JsonNode block : JSON.readTree(res.body()).path("content"))
            if ("tool_use".equals(block.path("type").asText())) return block.path("input");
        throw new IllegalStateException("no tool_use block in response");
    }

    static Object body(String model, String raw) {
        var schema = JSON.createObjectNode().put("type", "object");
        var props = schema.putObject("properties");
        props.putObject("category").put("type", "string").putArray("enum").add("AUTOS").add("RENTALS").add("BUY_SELL");
        props.putObject("maxPrice").put("type", "integer").put("description", "maximum price in CAD");
        props.putObject("minPrice").put("type", "integer");
        props.putObject("maxKm").put("type", "integer").put("description", "maximum odometer km (vehicles)");
        props.putObject("minBedrooms").put("type", "integer");
        props.putObject("city").put("type", "string").put("description", "city named by the user, e.g. Toronto");
        props.putObject("radiusKm").put("type", "number");
        props.putObject("keywords").put("type", "array").putObject("items").put("type", "string");
        schema.putArray("required").add("keywords");
        var root = JSON.createObjectNode().put("model", model).put("max_tokens", 300).put("system", SYSTEM + "Call the set_search_intent tool.");
        root.putArray("tools").addObject().put("name", "set_search_intent")
                .put("description", "Record the structured search intent").set("input_schema", schema);
        root.putObject("tool_choice").put("type", "tool").put("name", "set_search_intent");
        root.putArray("messages").addObject().put("role", "user").put("content", raw);
        return root;
    }
}
