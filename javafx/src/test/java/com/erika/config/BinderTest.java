package com.erika.config;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BinderTest {

    public static class Probe {
        @ConfigKey(value = "probe.name", aliases = {"probe.alias"}, env = "PROBE_NAME", envAliases = {"PROBE_NAME_ALT"}, yamlPath = "name")
        public String name = "default-name";
        @ConfigKey(value = "probe.count", env = "PROBE_COUNT", yamlPath = "count")
        public int count = 7;
        @ConfigKey(value = "probe.ratio", env = "PROBE_RATIO", yamlPath = "ratio")
        public double ratio = 0.5;
        @ConfigKey(value = "probe.enabled", env = "PROBE_ENABLED", yamlPath = "enabled")
        public boolean enabled = true;
        @ConfigKey(value = "probe.tags", env = "PROBE_TAGS", yamlPath = "tags")
        public List<String> tags = List.of("d1");
        @ConfigKey(value = "probe.secret", env = "PROBE_SECRET", yamlPath = "secret", secret = true)
        public String secret = "default-secret";
        @ConfigKey(value = "probe.key", env = "PROBE_KEY", yamlPath = "key", secret = true)
        public String key = null;
    }

    public static class NestedProbe {
        public Probe probe = new Probe();
    }

    private static Probe bind(Map<String, Object> yaml, Map<String, String> props, Map<String, String> env) {
        return ConfigBinder.bind(Probe.class, yaml, props, env);
    }

    @Test void defaultsWhenNoSources() {
        Probe p = bind(Map.of(), Map.of(), Map.of());
        assertEquals("default-name", p.name);
        assertEquals(7, p.count);
        assertEquals(0.5, p.ratio, 1e-9);
        assertTrue(p.enabled);
        assertEquals(List.of("d1"), p.tags);
    }

    @Test void priorityPropOverEnvOverYamlOverDefault() {
        Map<String, Object> yaml = Map.of("name", "yaml-name", "count", 1, "ratio", 0.1);
        Map<String, String> env = Map.of("PROBE_NAME", "env-name", "PROBE_COUNT", "2", "PROBE_RATIO", "0.2");
        Map<String, String> props = Map.of("probe.name", "prop-name");

        Probe p = bind(yaml, props, env);
        assertEquals("prop-name", p.name);   // prop wins
        assertEquals(2, p.count);            // env over yaml
        assertEquals(0.2, p.ratio, 1e-9);    // env over yaml

        p = bind(yaml, Map.of(), env);
        assertEquals("env-name", p.name);

        p = bind(yaml, Map.of(), Map.of());
        assertEquals("yaml-name", p.name);
        assertEquals(1, p.count);
        assertEquals(0.1, p.ratio, 1e-9);
    }

    @Test void blankPropFallsThroughToEnv() {
        Probe p = bind(Map.of(), Map.of("probe.name", "  "), Map.of("PROBE_NAME", "env-name"));
        assertEquals("env-name", p.name);
    }

    @Test void aliasesForPropAndEnv() {
        Probe p = bind(Map.of(), Map.of("probe.alias", "alias-name"), Map.of());
        assertEquals("alias-name", p.name);
        p = bind(Map.of(), Map.of(), Map.of("PROBE_NAME_ALT", "alt-env-name"));
        assertEquals("alt-env-name", p.name);
    }

    @Test void yamlPlaceholderResolvesFromEnv() {
        Probe p = bind(Map.of("key", "${PROBE_KEY}"), Map.of(), Map.of("PROBE_KEY", "from-env"));
        assertEquals("from-env", p.key);
    }

    @Test void yamlPlaceholderMissingEnvIsNull() {
        Probe p = bind(Map.of("key", "${PROBE_KEY}"), Map.of(), Map.of());
        assertNull(p.key);
    }

    @Test void yamlPlaceholderBlankEnvIsNull() {
        Probe p = bind(Map.of("key", "${PROBE_KEY}"), Map.of(), Map.of("PROBE_KEY", "  "));
        assertNull(p.key);
    }

    @Test void yamlPlaceholderSecretWithMissingEnvStaysNull() {
        Probe p = bind(Map.of("key", "${PROBE_KEY}", "secret", "${PROBE_SECRET}"), Map.of(), Map.of());
        assertNull(p.key);
        assertNull(p.secret); // not default-secret
    }

    @Test void listFromYamlList() {
        Probe p = bind(Map.of("tags", List.of("a", "b", "c")), Map.of(), Map.of());
        assertEquals(List.of("a", "b", "c"), p.tags);
    }

    @Test void listFromCommaSeparatedString() {
        Probe p = bind(Map.of(), Map.of("probe.tags", "a, b ,c"), Map.of());
        assertEquals(List.of("a", "b", "c"), p.tags);
    }

    @Test void parseErrorKeepsDefaultAndWarns() {
        PrintStream orig = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (var ps = new PrintStream(buf, true, StandardCharsets.UTF_8)) {
            System.setErr(ps);
            Probe p = bind(Map.of("count", "not-a-number"), Map.of(), Map.of());
            assertEquals(7, p.count);
            assertEquals(0.5, p.ratio, 1e-9);
        } finally {
            System.setErr(orig);
        }
        assertTrue(buf.toString(StandardCharsets.UTF_8).contains("WARNING"),
                "expected WARNING, got: " + buf);
    }

    @Test void booleanParsingVariants() {
        assertTrue(bind(Map.of(), Map.of("probe.enabled", "no"), Map.of()).enabled == false);
        assertTrue(bind(Map.of(), Map.of("probe.enabled", "1"), Map.of()).enabled);
        assertFalse(bind(Map.of(), Map.of("probe.enabled", "0"), Map.of()).enabled);
    }

    @Test void secretMaskedInToString() throws Exception {
        // ErikaProperties masks secrets in nested toString; Binder masks via describe.
        assertEquals("***", ConfigBinder.describe("hunter2",
                Probe.class.getDeclaredField("key")));
        Probe p = bind(Map.of(), Map.of("probe.secret", "hunter2"), Map.of());
        assertEquals("hunter2", p.secret);
    }

    @Test void erikaNestedYamlPath() {
        Map<String, Object> yaml = Map.of("erika", Map.of("probe", Map.of("name", "erika-yaml-name")));
        NestedProbe np = ConfigBinder.bind(NestedProbe.class, yaml, Map.of(), Map.of());
        assertEquals("erika-yaml-name", np.probe.name);
    }

    @Test void legacyTopLevelYamlPath() {
        Map<String, Object> yaml = Map.of("probe", Map.of("name", "legacy-yaml-name"));
        NestedProbe np = ConfigBinder.bind(NestedProbe.class, yaml, Map.of(), Map.of());
        assertEquals("legacy-yaml-name", np.probe.name);
    }
}
