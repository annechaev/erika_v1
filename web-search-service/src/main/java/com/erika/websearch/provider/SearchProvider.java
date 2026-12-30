package com.erika.websearch.provider;

import com.erika.websearch.config.AppConfig;

public interface SearchProvider {
    String name();
    boolean isEnabled(AppConfig config);
    ProviderResult search(String query, AppConfig config);
}
