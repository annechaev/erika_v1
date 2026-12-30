package com.erika.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DtoTest {
    private static final ObjectMapper JSON = JsonConfig.mapper();

    @Test void searchRequestAliases() throws Exception {
        assertEquals("hi", JSON.readValue("{\"q\":\"hi\"}", SearchDtos.Request.class).query());
        assertEquals("exa", JSON.readValue("{\"text\":\"hi\",\"backend\":\"exa\"}", SearchDtos.Request.class).provider());
        assertEquals("{\"query\":\"hi\",\"provider\":\"exa\"}", JSON.writeValueAsString(new SearchDtos.Request("hi", "exa")));
    }

    @Test void searchResultSnippetOrContent() throws Exception {
        assertEquals("from content", JSON.readValue("{\"title\":\"t\",\"url\":\"u\",\"content\":\"from content\"}", SearchDtos.Result.class).snippetOrContent());
        assertEquals("from snippet", JSON.readValue("{\"title\":\"t\",\"url\":\"u\",\"snippet\":\"from snippet\",\"unknown\":1}", SearchDtos.Result.class).snippetOrContent());
    }

    @Test void searchResponseDeserializes() throws Exception {
        var r = JSON.readValue("{\"query\":\"q\",\"provider\":\"exa\",\"results\":[{\"title\":\"t\",\"url\":\"u\",\"snippet\":\"s\"}]}", SearchDtos.Response.class);
        assertEquals(1, r.results().size());
        assertEquals("t", r.results().get(0).title());
    }

    @Test void exaRequestHasNoProvider() throws Exception {
        String json = JSON.writeValueAsString(new SearchDtos.ExaRequest("q", 5));
        assertTrue(json.contains("\"numResults\":5"));
        assertFalse(json.contains("provider"));
        var r = JSON.readValue("{\"results\":[{\"title\":\"t\",\"url\":\"u\",\"text\":\"body text\"}]}", SearchDtos.ExaResponse.class);
        assertEquals("body text", r.results().get(0).snippetOrText());
    }

    @Test void ttsRoundTrip() throws Exception {
        var resp = JSON.readValue("{\"status\":\"ok\",\"bytes\":10,\"sample_rate\":24000}", TtsDtos.Response.class);
        assertTrue(resp.ok()); assertEquals(10, resp.bytes());
        assertEquals("{\"type\":\"synthesize\",\"text\":\"hi\"}", JSON.writeValueAsString(new TtsDtos.SynthesizeRequest("hi")));
    }

    @Test void sadoMessage() throws Exception {
        assertEquals("hello", JSON.readValue("{\"type\":\"partial\",\"text\":\"hello\"}", SadoDtos.Message.class).text());
        assertEquals("{\"type\":\"end\"}", JSON.writeValueAsString(new SadoDtos.EndRequest()));
    }
}
