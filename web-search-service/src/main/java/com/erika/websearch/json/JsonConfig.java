package com.erika.websearch.json;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
/** Single shared ObjectMapper for web-search-service. */
public final class JsonConfig {
    private static final ObjectMapper INSTANCE = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);
    private JsonConfig() {}
    public static ObjectMapper mapper() { return INSTANCE; }
}

