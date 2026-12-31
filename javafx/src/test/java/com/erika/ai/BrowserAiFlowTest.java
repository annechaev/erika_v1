package com.erika.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BrowserAiFlowTest {
    @Test void simple() {
        assertEquals("hello world", BrowserAiFlow.extractJsonString("{\"query\": \"hello world\"}", "query"));
    }
    @Test void missingKeyReturnsNull() {
        assertNull(BrowserAiFlow.extractJsonString("{\"need_search\": true}", "query"));
        assertNull(BrowserAiFlow.extractJsonString(null, "query"));
    }
    @Test void escapedQuotes() {
        assertEquals("he said \"hi\"", BrowserAiFlow.extractJsonString("{\"query\": \"he said \\\"hi\\\"\"}", "query"));
    }
    @Test void garbageReturnsNull() {
        assertNull(BrowserAiFlow.extractJsonString("not json at all", "query"));
        assertNull(BrowserAiFlow.extractJsonString("{\"query\": 42}", "query"));
        assertNull(BrowserAiFlow.extractJsonString("{\"query\": \"unterminated", "query"));
    }
}
