package com.erika.config;

import java.lang.reflect.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Reflection binder for {@link ConfigKey} fields. Sources are passed in
 * (not read from System directly), so tests can substitute them.
 * Priority: system property &gt; env &gt; YAML &gt; field default.
 * YAML values that are whole-value placeholders {@code "${VAR}"} resolve
 * from env; blank/missing env resolves to null (as the old
 * {@code resolveEnvPlaceholder}). A parse error keeps the field default
 * and logs a WARNING to stderr.
 */
public final class ConfigBinder {
    private ConfigBinder() {}

    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{([^}]+)\\}$");

    public static <T> T bind(Class<T> type, Map<String, Object> yaml,
                             Map<String, String> props, Map<String, String> env) {
        Map<String, Object> y = yaml != null ? yaml : Map.of();
        Map<String, String> p = props != null ? props : Map.of();
        Map<String, String> e = env != null ? env : Map.of();
        T instance = instantiate(type);
        bindObject(instance, type, y, p, e, null);
        return instance;
    }

    /** Loads {@code application.yml} from the classpath and binds it, using
     *  real system properties / environment. Falls back to defaults on any
     *  YAML problem. */
    public static <T> T load(Class<T> type) {
        Map<String, Object> yaml = loadYaml();
        Map<String, String> props = new HashMap<>();
        for (String k : System.getProperties().stringPropertyNames())
            props.put(k, System.getProperty(k));
        return bind(type, yaml, props, System.getenv());
    }

    private static Map<String, Object> loadYaml() {
        try (var in = ConfigBinder.class.getResourceAsStream("/application.yml")) {
            if (in == null) return Map.of();
            Object loaded = new org.yaml.snakeyaml.Yaml().load(in);
            if (loaded instanceof Map<?, ?> m) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> en : m.entrySet()) out.put(String.valueOf(en.getKey()), en.getValue());
                return out;
            }
        } catch (Exception ignored) { /* fall back to defaults */ }
        return Map.of();
    }

    private static void bindObject(Object instance, Class<?> type, Map<String, Object> yaml,
                                   Map<String, String> props, Map<String, String> env,
                                   Map<String, Object> section) {
        bindObject(instance, type, yaml, props, env, section, null);
    }

    private static void bindObject(Object instance, Class<?> type, Map<String, Object> yaml,
                                   Map<String, String> props, Map<String, String> env,
                                   Map<String, Object> section, String sectionName) {
        for (Field f : type.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            try {
                if (f.isAnnotationPresent(ConfigKey.class)) {
                    bindField(instance, f, yaml, props, env, section, sectionName);
                } else if (isNestedConfig(f.getType())) {
                    Object child = instantiate(f.getType());
                    String name = f.getType().getSimpleName().toLowerCase();
                    Map<String, Object> childSection = null;
                    if (section != null && section.get(name) instanceof Map<?, ?> m) childSection = castMap(m);
                    if (childSection == null && yaml.get("erika") instanceof Map<?, ?> em
                            && em.get(name) instanceof Map<?, ?> m) childSection = castMap(m);
                    if (childSection == null && yaml.get(name) instanceof Map<?, ?> m) childSection = castMap(m);
                    bindObject(child, f.getType(), yaml, props, env, childSection, name);
                    f.set(instance, child);
                }
            } catch (IllegalAccessException ex) {
                System.err.println("WARNING: ConfigBinder: cannot set " + type.getSimpleName() + "." + f.getName() + ": " + ex.getMessage());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> en : m.entrySet()) out.put(String.valueOf(en.getKey()), en.getValue());
        return out;
    }

    private static boolean isNestedConfig(Class<?> c) {
        if (c.isPrimitive() || c.isEnum() || c.isInterface() || c.isArray() || c.isRecord()) return false;
        if (c == String.class || c == Integer.class || c == Long.class || c == Double.class
                || c == Boolean.class || List.class.isAssignableFrom(c) || Map.class.isAssignableFrom(c)
                || java.math.BigDecimal.class.isAssignableFrom(c) || java.math.BigInteger.class.isAssignableFrom(c)
                || c.getPackageName().startsWith("java.")) return false;
        return true;
    }

    private static void bindField(Object instance, Field f, Map<String, Object> yaml,
                                  Map<String, String> props, Map<String, String> env,
                                  Map<String, Object> section, String sectionName) throws IllegalAccessException {
        ConfigKey key = f.getAnnotation(ConfigKey.class);
        Object raw = null;
        boolean found = false;
        boolean yamlPlaceholderNull = false; // YAML "${VAR}" with blank/missing env -> null (old resolveEnvPlaceholder)
        // 1. system properties: value then aliases
        for (String name : chain(key.value(), key.aliases())) {
            String v = props.get(name);
            if (v != null && !v.isBlank()) { raw = v.trim(); found = true; break; }
        }
        // 2. env
        if (!found) for (String name : chain(key.env(), key.envAliases())) {
            if (name.isBlank()) continue;
            String v = env.get(name);
            if (v != null && !v.isBlank()) { raw = v.trim(); found = true; break; }
        }
        // 3. YAML (placeholder expands via env, blank/missing -> null)
        if (!found && !key.yamlPath().isBlank()) {
            Object v = yamlLookup(yaml, section, sectionName, key.yamlPath());
            if (v != null) {
                Object resolved = resolvePlaceholder(String.valueOf(v).trim(), env);
                if (resolved == null) {
                    // only a placeholder can resolve to null; plain null YAML values mean "no value"
                    if (PLACEHOLDER.matcher(String.valueOf(v).trim()).matches()) yamlPlaceholderNull = true;
                } else if (!String.valueOf(resolved).isBlank()) { raw = v; found = true; }
            }
        }
        if (yamlPlaceholderNull) { // secret keys stay null instead of default; others keep default (default == null for secrets)
            if (f.getType() == String.class) f.set(instance, null);
            return;
        }
        if (!found) return;
        Object converted;
        try {
            converted = convert(raw, f, env);
        } catch (Exception ex) {
            System.err.println("WARNING: ConfigBinder: invalid value for " + f.getDeclaringClass().getSimpleName()
                    + "." + f.getName() + " (" + raw + "): " + ex.getMessage() + " - keeping default");
            return;
        }
        if (converted == null) return;
        // Preserve original Config normalizations (lowercase / clamping).
        if (converted instanceof String s && Set.of("mode", "backend", "sadoLang").contains(f.getName()))
            converted = s.trim().toLowerCase();
        if (converted instanceof Integer i && f.getDeclaringClass().getSimpleName().equals("Search")) {
            if (f.getName().equals("timeoutMs")) converted = Math.max(1, i);
            else if (f.getName().equals("maxResults")) converted = Math.max(1, Math.min(20, i));
            else if (f.getName().equals("browserCooldownMs")) converted = Math.max(0, i);
        }
        f.set(instance, converted);
    }

    private static List<String> chain(String first, String[] rest) {
        List<String> out = new ArrayList<>();
        if (first != null && !first.isBlank()) out.add(first);
        for (String s : rest) if (s != null && !s.isBlank() && !out.contains(s)) out.add(s);
        return out;
    }

    /** YAML lookup: absolute (yaml root) if section == null, else relative to section.
     *  Handles nested paths like "browser.url". Also honours the legacy top-level
     *  sections ("ai", "tts", "stt", "session", "search") when binding a nested
     *  class whose section was not resolved from "erika". */
    /** yamlPath is relative to the enclosing section when it was resolved
     *  (e.g. section=erika.ai, path="url"); when the section is null (legacy
     *  top-level), try the path as-is and with the section name prepended.
     *  The full absolute path (with "erika.") is also tried. */
    private static Object yamlLookup(Map<String, Object> yaml, Map<String, Object> section,
                                     String sectionName, String path) {
        String[] parts = path.split("\\.");
        List<List<String>> candidates = new ArrayList<>();
        if (section != null) candidates.add(List.of(parts));
        if (sectionName != null) {
            List<String> withSection = new ArrayList<>(List.of(sectionName)); withSection.addAll(List.of(parts));
            candidates.add(withSection);
            List<String> withErika = new ArrayList<>(List.of("erika", sectionName)); withErika.addAll(List.of(parts));
            candidates.add(withErika);
        }
        candidates.add(List.of(parts)); // top-level fallback (legacy)
        for (List<String> cand : candidates) {
            Object cur = yaml;
            boolean ok = true;
            for (String part : cand) {
                if (!(cur instanceof Map<?, ?> m)) { ok = false; break; }
                cur = m.get(part);
                if (cur == null) { ok = false; break; }
            }
            if (ok) return cur;
        }
        return null;
    }

    private static Object resolvePlaceholder(String value, Map<String, String> env) {
        var m = PLACEHOLDER.matcher(value);
        if (!m.matches()) return value;
        String v = env.get(m.group(1));
        return (v != null && !v.isBlank()) ? v.trim() : null;
    }

    private static Object convert(Object raw, Field f, Map<String, String> env) throws Exception {
        Class<?> t = f.getType();
        // List<String>: YAML list or comma-separated string
        if (List.class.isAssignableFrom(t)) {
            List<String> out = new ArrayList<>();
            if (raw instanceof List<?> list) {
                for (Object o : list) out.add(String.valueOf(o).trim());
                return out;
            }
            if (raw instanceof String s) {
                for (String part : s.split(",")) if (!part.isBlank()) out.add(part.trim());
                return out;
            }
            throw new IllegalArgumentException("not a list or comma-separated string: " + raw);
        }
        String s = String.valueOf(raw).trim();
        if (t == String.class) {
            Object resolved = resolvePlaceholder(s, env);
            return resolved == null ? null : String.valueOf(resolved);
        }
        if (t == int.class || t == Integer.class) return Integer.parseInt(s);
        if (t == long.class || t == Long.class) return Long.parseLong(s);
        if (t == double.class || t == Double.class) return Double.parseDouble(s);
        if (t == boolean.class || t == Boolean.class) {
            if ("true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(s) || "0".equals(s) || "no".equalsIgnoreCase(s)) return Boolean.FALSE;
            throw new IllegalArgumentException("not a boolean: " + s);
        }
        throw new IllegalArgumentException("unsupported type: " + t);
    }

    private static <T> T instantiate(Class<T> type) {
        try { return type.getDeclaredConstructor().newInstance(); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("cannot instantiate " + type, e); }
    }

    /** Secret-safe toString helper used by ErikaProperties. */
    public static String describe(Object o, Field f) {
        ConfigKey k = f.getAnnotation(ConfigKey.class);
        if (k != null && k.secret()) return "***";
        return String.valueOf(o);
    }
}
