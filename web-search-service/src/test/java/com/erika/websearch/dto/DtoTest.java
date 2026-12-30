package com.erika.websearch.dto;

import com.erika.websearch.dto.exa.ExaDtos;
import com.erika.websearch.json.JsonConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DtoTest {
    private static final ObjectMapper JSON = JsonConfig.mapper();

    @Test void requestAliasesAndIgnoreUnknown() throws Exception {
        assertEquals("hi", JSON.readValue("{\"q\":\"hi\",\"extra\":1}", SearchRequest.class).query());
        assertEquals("exa", JSON.readValue("{\"text\":\"hi\",\"backend\":\"exa\"}", SearchRequest.class).provider());
        assertFalse(JSON.readValue("{\"query\":\"  \"}", SearchRequest.class).hasQuery());
    }

    @Test void resultNormalization() throws Exception {
        var r = JSON.readValue("{\"title\":\" t \",\"url\":\"u\",\"text\":\"body\"}", SearchResult.class);
        assertEquals(" t ", r.title()); assertEquals("body", r.snippet());
        assertEquals("t", SearchResult.of(" t ", " s ", "u").title());
        assertEquals("{\"title\":\"t\",\"snippet\":\"s\",\"url\":\"u\",\"content\":\"s\"}",
                JSON.writeValueAsString(SearchResult.of("t", "s", "u")));
    }

    @Test void responseEmptyResults() throws Exception {
        var resp = JSON.readValue("{\"query\":\"x\",\"provider\":null,\"results\":[]}", SearchResponse.class);
        assertNotNull(resp.results()); assertTrue(resp.results().isEmpty());
    }

    @Test void exaRequestNoProvider() throws Exception {
        String json = JSON.writeValueAsString(new ExaDtos.Request("q", 5));
        assertTrue(json.contains("\"numResults\":5"));
        assertFalse(json.contains("provider"));
        var r = JSON.readValue("{\"results\":[{\"title\":\"t\",\"url\":\"u\",\"text\":\"txt\"}]}", ExaDtos.Response.class);
        assertEquals("txt", r.results().get(0).snippet());
    }

    @Test void healthAndError() throws Exception {
        assertEquals("ok", JSON.readValue("{\"status\":\"ok\"}", HealthResponse.class).status());
        assertEquals("bad", JSON.readValue("{\"error\":\"bad\"}", ErrorResponse.class).error());
    }
}
