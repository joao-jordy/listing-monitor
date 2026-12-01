package com.kijiji.monitor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** Container healthcheck for the shell-less image: exit 0 when /health answers 200. */
public final class Health {
    public static void main(String[] args) throws Exception {
        var res = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + System.getenv().getOrDefault("PORT", "8080") + "/health")).build(),
                HttpResponse.BodyHandlers.discarding());
        System.exit(res.statusCode() == 200 ? 0 : 1);
    }
}
