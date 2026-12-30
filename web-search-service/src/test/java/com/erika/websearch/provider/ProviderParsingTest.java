package com.erika.websearch.provider;

import com.erika.websearch.dto.exa.ExaDtos;
import com.erika.websearch.dto.tavily.TavilyDtos;
import com.erika.websearch.json.JsonConfig;
import java.net.http.HttpClient;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProviderParsingTest {
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = JsonConfig.mapper();
    private final ExaProvider exa = new ExaProvider(HttpClient.newHttpClient());

    @Test void ddgHtmlParsesAndUnwraps() {
        String html = "<a rel=\"nofollow\" href=\"/l/?uddg=https%3A%2F%2Fexample.com%2Fx&amp;rut=1\" class=\"result__a\">Title</a>"
                + "<a class=\"result__snippet\">Snippet</a>";
        var r = DdgProvider.parseDdgHtml(html, 5);
        assertEquals(1, r.size()); assertEquals("https://example.com/x", r.get(0).url());
        assertEquals("Title", r.get(0).title()); assertEquals("Snippet", r.get(0).snippet());
    }
    @Test void ddgLiteParses() {
        var r = DdgProvider.parseDdgLite("<a class=\"result-link\" href=\"https://example.com\">T</a><td class=\"result-snippet\">S</td>", 5);
        assertEquals(1, r.size()); assertEquals("https://example.com", r.get(0).url());
    }
    @Test void exaMcpTextParses() {
        String text = "Title: Hello\nURL: https://example.com\nHighlights: one\ntwo\n\n---\n\nTitle: Second\nURL: https://example.com/2";
        var r = ExaProvider.parseExaMcpText(text);
        assertEquals(2, r.size()); assertEquals("one two", r.get(0).snippet());
    }
    @Test void exaMcpExtract() throws Exception {
        String body = "data: {\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}]}}\n";
        assertEquals("hi", ExaProvider.extractMcpText(body));
    }
    @Test void exaAndTavilyResponseDtos() throws Exception {
        assertEquals("txt", JSON.readValue("{\"results\":[{\"title\":\"t\",\"url\":\"u\",\"text\":\"txt\"}]}", ExaDtos.Response.class).results().get(0).snippet());
        assertEquals("c", JSON.readValue("{\"results\":[{\"title\":\"t\",\"url\":\"u\",\"content\":\"c\"}]}", TavilyDtos.Response.class).results().get(0).content());
        assertTrue(JSON.writeValueAsString(TavilyDtos.Request.basic("q", 3, "k")).contains("\"api_key\":\"k\""));
    }
}
