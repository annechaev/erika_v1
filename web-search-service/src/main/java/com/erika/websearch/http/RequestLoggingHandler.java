package com.erika.websearch.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Synchronous one-line-per-request access log. Wraps any HttpHandler.
 * Decision: path logged WITHOUT query (avoids secret query params). Bodies and
 * sensitive headers (x-api-key/Authorization/Cookie) are never logged.
 * WebSocket handshakes (Upgrade: websocket) are skipped: no [http] line.
 * No SLF4J/Logback in this project, so System.out with [http]/[http][ERROR] prefixes.
 * Logging is synchronous (System.out.println) as required.
 */
public final class RequestLoggingHandler implements HttpHandler {
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private final HttpHandler delegate;
    private final PrintStream out;

    public RequestLoggingHandler(HttpHandler delegate) {
        this(delegate, System.out);
    }

    public RequestLoggingHandler(HttpHandler delegate, PrintStream out) {
        this.delegate = delegate;
        this.out = out;
    }

    public static boolean isWebSocket(HttpExchange ex) {
        List<String> upgrade = ex.getRequestHeaders().get("Upgrade");
        boolean upgradeWs = upgrade != null && upgrade.stream()
                .anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains("websocket"));
        if (upgradeWs) return true;
        List<String> conn = ex.getRequestHeaders().get("Connection");
        boolean connUpgrade = conn != null && conn.stream()
                .anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains("upgrade"));
        // Second condition requires an Upgrade header present (any value).
        return connUpgrade && upgrade != null && !upgrade.isEmpty();
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        long start = System.nanoTime();
        if (isWebSocket(ex)) {
            // WebSocket handshake: not a synchronous request; delegate unchanged, no [http] log.
            delegate.handle(ex);
            return;
        }
        LoggedHttpExchange logged = new LoggedHttpExchange(ex);
        Throwable error = null;
        try {
            delegate.handle(logged);
        } catch (Throwable t) {
            error = t;
            throw t; // preserve current behaviour: do not swallow / re-send
        } finally {
            int status = logged.getLoggedStatus();
            if (status < 0) status = error != null ? 500 : 0;
            StringBuilder sb = new StringBuilder(256);
            if (status >= 500) sb.append("[http][ERROR] ");
            else sb.append("[http] ");
            sb.append(TS.format(Instant.now()));
            sb.append(" method=").append(ex.getRequestMethod());
            // Path only, no query string.
            String path = ex.getRequestURI().getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            sb.append(" path=").append(path);
            sb.append(" status=").append(status);
            sb.append(" duration_ms=").append((System.nanoTime() - start) / 1_000_000L);
            sb.append(" resp_bytes=").append(logged.getLoggedBytesWritten());
            sb.append(" client=").append(ex.getRemoteAddress() != null ? ex.getRemoteAddress().getAddress().getHostAddress() : "-");
            sb.append(" ua=\"").append(truncate(quote(ex.getRequestHeaders().getFirst("User-Agent")), 200)).append('"');
            sb.append(" ws=false");
            if (error != null) {
                sb.append(" error=").append(truncate(error.getClass().getSimpleName()
                        + (error.getMessage() != null ? ": " + error.getMessage() : ""), 200));
            }
            out.println(sb);
            out.flush();
        }
    }

    private static String quote(String s) {
        if (s == null) return "";
        return s.replace('\\', ' ').replace('"', '\'').replace('\n', ' ').replace('\r', ' ');
    }
    private static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
