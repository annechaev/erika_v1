package com.erika.websearch.provider;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ProviderRegistry {
    private final Map<String, SearchProvider> byName;
    public ProviderRegistry(SearchProvider... providers) {
        Map<String, SearchProvider> m = new LinkedHashMap<>();
        for (SearchProvider p : providers) m.put(p.name(), p);
        this.byName = Map.copyOf(m);
    }
    public SearchProvider get(String name) { return byName.get(name); }
    public boolean contains(String name) { return byName.containsKey(name); }
}
