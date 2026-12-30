package com.erika.services;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fallback/cooldown tests for {@link SearchService} using only the JDK
 * {@link HttpServer} on ephemeral ports — no DuckDuckGo, Exa or browser.
 * The api endpoint is emulated via the test constructor's apiUrl/apiLiteUrl;
 * the browser endpoint via browserUrl.
 */
class SearchServiceTest {

    // DDG HTML body with one parseable result (class="result__a" / result__snippet).
    private static final String API_HTML_200 =
            "<a class=\"result__a\" href=\"//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2F\">Example Title</a>"
                    + "<a class=\"result__snippet\">Example snippet</a>";
    // Browser server body: JSON with an "html" field containing plain text.
    private static final String BROWSER_JSON_200 =
            "{\"html\":\"<p>Browser page text</p>\"}";

    private HttpServer apiServer;
    private HttpServer liteServer;
    private HttpServer browserServer;
    private HttpServer webSearchServer;
    private final AtomicInteger apiHits = new AtomicInteger();
    private final AtomicInteger liteHits = new AtomicInteger();
    private final AtomicInteger browserHits = new AtomicInteger();
    private final AtomicInteger webSearchHits = new AtomicInteger();
    private volatile int webSearchStatus = 200;
    private volatile String webSearchBody =
            "{\"query\":\"hello\",\"provider\":\"exa\",\"results\":["
                    + "{\"title\":\"Web Title\",\"url\":\"https://example.com/\","
                    + "\"snippet\":\"Web snippet\",\"content\":\"Web snippet\"}]}";
    private volatile int apiStatus = 200;
    private volatile String apiBody = API_HTML_200;

    @BeforeEach
    void setUp() throws IOException {
        apiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        apiServer.createContext("/html/", ex -> respond(ex, apiStatus, apiBody, apiHits));
        apiServer.start();

        liteServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        liteServer.createContext("/lite/", ex -> respond(ex, apiStatus, apiBody, liteHits));
        liteServer.start();

        browserServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        browserServer.createContext("/search", ex -> respond(ex, 200, BROWSER_JSON_200, browserHits));
        browserServer.start();

        webSearchServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        webSearchServer.createContext("/search", ex -> respond(ex, webSearchStatus, webSearchBody, webSearchHits));
        webSearchServer.start();
    }

    @AfterEach
    void tearDown() {
        apiServer.stop(0);
        liteServer.stop(0);
        browserServer.stop(0);
        webSearchServer.stop(0);
    }

    private static void respond(HttpExchange ex, int status, String body, AtomicInteger hits)
            throws IOException {
        hits.incrementAndGet();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private SearchService apiService(long cooldownMs) {
        return new SearchService("api", "duckduckgo",
                "http://127.0.0.1:" + apiServer.getAddress().getPort() + "/html/",
                "http://127.0.0.1:" + liteServer.getAddress().getPort() + "/lite/",
                "http://127.0.0.1:" + browserServer.getAddress().getPort(),
                null, cooldownMs, 5, 5000);
    }

    private SearchService browserService(long cooldownMs) {
        return new SearchService("browser", "duckduckgo",
                "http://127.0.0.1:" + apiServer.getAddress().getPort() + "/html/",
                "http://127.0.0.1:" + liteServer.getAddress().getPort() + "/lite/",
                "http://127.0.0.1:" + browserServer.getAddress().getPort(),
                null, cooldownMs, 5, 5000);
    }

    private SearchService webSearchService(long cooldownMs) {
        return new SearchService("api", "exa",
                "http://127.0.0.1:" + apiServer.getAddress().getPort() + "/html/",
                "http://127.0.0.1:" + liteServer.getAddress().getPort() + "/lite/",
                "http://127.0.0.1:" + browserServer.getAddress().getPort(),
                "http://127.0.0.1:" + webSearchServer.getAddress().getPort(),
                cooldownMs, 5, 5000);
    }

    // (a) api 200 -> results from api, no cooldown, browser not called.
    @Test
    void api200ReturnsResultsWithoutFallback() {
        SearchService svc = apiService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals("Example Title", results.get(0).title());
        assertEquals(1, apiHits.get());
        assertEquals(0, liteHits.get());
        assertEquals(0, browserHits.get());
        assertFalse(svc.isInCooldown());
    }

    // (b) api 202 -> fallback to browser + cooldown; next search goes straight to browser.
    @Test
    void api202FallsBackToBrowserAndActivatesCooldown() {
        apiStatus = 202;
        SearchService svc = apiService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertTrue(results.get(0).snippet().contains("Browser page text"));
        assertEquals(1, apiHits.get());
        assertEquals(1, browserHits.get());
        assertTrue(svc.isInCooldown());

        List<SearchService.Result> second = svc.search("again");
        assertEquals(1, second.size());
        assertEquals(1, apiHits.get(), "cooldown: api must not be called again");
        assertEquals(2, browserHits.get());
    }

    // (c) api 429 -> same as 202.
    @Test
    void api429FallsBackToBrowserAndActivatesCooldown() {
        apiStatus = 429;
        SearchService svc = apiService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals(1, apiHits.get());
        assertEquals(1, browserHits.get());
        assertTrue(svc.isInCooldown());
    }

    // (d) api 500 -> same as 202.
    @Test
    void api500FallsBackToBrowserAndActivatesCooldown() {
        apiStatus = 500;
        SearchService svc = apiService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals(1, apiHits.get());
        assertEquals(1, browserHits.get());
        assertTrue(svc.isInCooldown());
    }

    // (e) api 200 with empty list -> no fallback, no cooldown (lite also 200-empty).
    @Test
    void api200EmptyDoesNotFallBack() {
        apiBody = "<html></html>";
        SearchService svc = apiService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertTrue(results.isEmpty());
        assertEquals(1, apiHits.get());
        assertEquals(1, liteHits.get(), "200-empty HTML retries lite, still no browser fallback");
        assertEquals(0, browserHits.get());
        assertFalse(svc.isInCooldown());
    }

    // (f) mode=browser -> straight to browser, cooldown untouched.
    @Test
    void browserModeGoesStraightToBrowser() {
        SearchService svc = browserService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals(0, apiHits.get());
        assertEquals(0, liteHits.get());
        assertEquals(1, browserHits.get());
        assertFalse(svc.isInCooldown());
    }

    // (h) backend=exa with webSearchUrl set -> POST to 9004-style service, no browser.
    @Test
    void webSearchBackendUsesWebSearchService() {
        SearchService svc = webSearchService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals("Web Title", results.get(0).title());
        assertEquals("https://example.com/", results.get(0).url());
        assertEquals("Web snippet", results.get(0).snippet());
        assertEquals(1, webSearchHits.get());
        assertEquals(0, browserHits.get());
        assertEquals(0, apiHits.get());
        assertFalse(svc.isInCooldown());
    }

    // (i) web-search 422 -> contract error: one attempt, no browser fallback, no retry.
    @Test
    void webSearch422DoesNotFallBackToBrowser() {
        webSearchStatus = 422;
        webSearchBody = "{\"detail\":[{\"loc\":[\"body\",\"query\"],\"msg\":\"Field required\"}]}";
        SearchService svc = webSearchService(3_600_000);
        assertTrue(svc.search("hello").isEmpty());
        assertEquals(1, webSearchHits.get(), "exactly one attempt, no retry on 4xx");
        assertEquals(0, browserHits.get(), "4xx must not fall back to browser");
    }

    // (j) web-search 502 -> provider failure: fallback to browser.
    @Test
    void webSearch502FallsBackToBrowser() {
        webSearchStatus = 502;
        webSearchBody = "{\"error\":\"all providers down\"}";
        SearchService svc = webSearchService(3_600_000);
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertTrue(results.get(0).snippet().contains("Browser page text"));
        assertEquals(1, webSearchHits.get());
        assertEquals(1, browserHits.get());
    }

    // (g) cooldown expires -> api tried again.
    @Test
    void expiredCooldownRetriesApi() throws InterruptedException {
        apiStatus = 202;
        SearchService svc = apiService(2000);
        assertEquals(1, svc.search("hello").size());
        assertTrue(svc.isInCooldown());

        Thread.sleep(2100);
        apiStatus = 200; // api healthy again
        List<SearchService.Result> results = svc.search("hello");
        assertEquals(1, results.size());
        assertEquals("Example Title", results.get(0).title());
        assertEquals(2, apiHits.get());
        assertFalse(svc.isInCooldown());
    }
}
