package com.erika.websearch.http;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class RequestLoggingHandlerTest {

    static class FakeExchange extends HttpExchange {
        final Headers reqHeaders = new Headers();
        final Headers respHeaders = new Headers();
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        final String method;
        final URI uri;
        volatile int status = -1;
        volatile long declaredLength = -1;

        FakeExchange(String method, String uri) {
            this.method = method;
            this.uri = URI.create(uri);
        }
        @Override public void sendResponseHeaders(int rCode, long responseLength) throws IOException {
            status = rCode; declaredLength = responseLength;
        }
        @Override public OutputStream getResponseBody() { return body; }
        @Override public InputStream getRequestBody() { return new ByteArrayInputStream(new byte[0]); }
        @Override public Headers getRequestHeaders() { return reqHeaders; }
        @Override public Headers getResponseHeaders() { return respHeaders; }
        @Override public URI getRequestURI() { return uri; }
        @Override public String getRequestMethod() { return method; }
        @Override public HttpContext getHttpContext() { return null; }
        @Override public void close() {}
        @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 54321); }
        @Override public InetSocketAddress getLocalAddress() { return new InetSocketAddress("127.0.0.1", 9004); }
        @Override public String getProtocol() { return "HTTP/1.1"; }
        @Override public int getResponseCode() { return status; }
        @Override public HttpPrincipal getPrincipal() { return null; }
        @Override public void setStreams(InputStream i, OutputStream o) {}
        @Override public Object getAttribute(String name) { return null; }
        @Override public void setAttribute(String name, Object value) {}
    }

    private static ByteArrayOutputStream capture() { return new ByteArrayOutputStream(); }

    @Test void logs200WithBytesAndPathWithoutQuery() throws IOException {
        var buf = capture();
        var h = new RequestLoggingHandler(ex -> {
            JsonResponder.send(ex, 200, "{\"ok\":true}");
        }, new PrintStream(buf, true, java.nio.charset.StandardCharsets.UTF_8));
        var ex = new FakeExchange("GET", "/health?secret=x-api-key-value");
        ex.reqHeaders.set("User-Agent", "test-agent");
        h.handle(ex);
        String line = buf.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(line.contains("[http] "), line);
        assertTrue(line.contains("method=GET path=/health status=200"), line);
        assertFalse(line.contains("secret") || line.contains("x-api-key-value"), line);
        assertTrue(line.contains("duration_ms="), line);
        assertTrue(line.contains("resp_bytes=" + ex.body.size()), line);
        assertTrue(line.contains("client=127.0.0.1"), line);
        assertTrue(line.contains("ua=\"test-agent\""), line);
        assertTrue(line.contains("ws=false"), line);
        // timestamp ISO-8601
        assertTrue(line.trim().matches(".*\\d{4}-\\d{2}-\\d{2}T.*\\.\\d{3}Z .*"), line);
    }

    @Test void logs400() throws IOException {
        var buf = capture();
        var h = new RequestLoggingHandler(ex -> JsonResponder.send(ex, 400, "{\"error\":\"bad\"}"),
                new PrintStream(buf, true, java.nio.charset.StandardCharsets.UTF_8));
        h.handle(new FakeExchange("POST", "/search"));
        String line = buf.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(line.contains("status=400"), line);
    }

    @Test void exceptionLogs500WithErrorAndRethrows() {
        var buf = capture();
        var h = new RequestLoggingHandler(ex -> { throw new IllegalStateException("boom"); },
                new PrintStream(buf, true, java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(IllegalStateException.class, () -> h.handle(new FakeExchange("GET", "/health")));
        String line = buf.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(line.contains("[http][ERROR]"), line);
        assertTrue(line.contains("status=500"), line);
        assertTrue(line.contains("error=IllegalStateException: boom"), line);
    }

    @Test void websocketUpgradeSkipped() throws IOException {
        var buf = capture();
        AtomicInteger calls = new AtomicInteger();
        var h = new RequestLoggingHandler(ex -> calls.incrementAndGet(),
                new PrintStream(buf, true, java.nio.charset.StandardCharsets.UTF_8));
        var ex = new FakeExchange("POST", "/search");
        ex.reqHeaders.set("Upgrade", "websocket");
        ex.reqHeaders.set("Connection", "Upgrade");
        h.handle(ex);
        assertEquals(1, calls.get());
        assertEquals("", buf.toString());
    }

    @Test void isWebSocketCombinations() {
        assertTrue(RequestLoggingHandler.isWebSocket(wsEx("WebSocket", null)));
        assertTrue(RequestLoggingHandler.isWebSocket(wsEx("WEBSOCKET", "keep-alive")));
        assertTrue(RequestLoggingHandler.isWebSocket(wsEx("h2c", "keep-alive, Upgrade")));
        assertFalse(RequestLoggingHandler.isWebSocket(wsEx(null, "Upgrade")));
        assertFalse(RequestLoggingHandler.isWebSocket(wsEx("h2c", "keep-alive")));
        assertFalse(RequestLoggingHandler.isWebSocket(wsEx(null, null)));
    }

    private static FakeExchange wsEx(String upgrade, String connection) {
        var ex = new FakeExchange("GET", "/");
        if (upgrade != null) ex.reqHeaders.set("Upgrade", upgrade);
        if (connection != null) ex.reqHeaders.set("Connection", connection);
        return ex;
    }
}
