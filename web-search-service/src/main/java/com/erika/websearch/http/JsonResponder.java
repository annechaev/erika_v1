package com.erika.websearch.http;

import com.erika.websearch.json.JsonConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class JsonResponder {
    private JsonResponder() {}
    public static void send(HttpExchange ex, int status, Object body) throws IOException {
        String json = JsonConfig.mapper().writeValueAsString(body);
        sendRaw(ex, status, json);
    }
    public static void sendRaw(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.getResponseBody().close();
    }
    public static String toJson(Object body) {
        try { return JsonConfig.mapper().writeValueAsString(body); }
        catch (JsonProcessingException e) { return "{\"error\":\"serialization error\"}"; }
    }
}
