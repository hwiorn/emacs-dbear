package org.dbear.nosql;

import org.dbear.plugin.PluginManagerFactory;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class NoSqlProviderRegistry {
    private static final Logger log = LoggerFactory.getLogger(NoSqlProviderRegistry.class);
    
    private final Map<String, NoSqlDriverProvider> providers = new java.util.concurrent.ConcurrentHashMap<>();
    
    public NoSqlProviderRegistry() {
        loadProviders();
        PluginManagerFactory.addReloadListener(this::reload);
    }

    public synchronized void reload() {
        providers.clear();
        loadProviders();
    }
    
    private synchronized void loadProviders() {
        List<NoSqlDriverProvider> extensions = PluginManagerFactory.getInstance()
            .getExtensions(NoSqlDriverProvider.class);
        
        for (NoSqlDriverProvider provider : extensions) {
            String driverId = provider.getDriverId();
            providers.put(driverId, provider);
            log.info("Registered NoSQL provider: {} ({}) - {}", 
                provider.getDriverName(), driverId, provider.getCategory());
        }
        
        log.info("Loaded {} NoSQL providers", providers.size());
    }
    
    public NoSqlDriverProvider get(String driverId) {
        return providers.get(driverId);
    }
    
    public List<NoSqlDriverProvider> list() {
        return List.copyOf(providers.values());
    }
    
    public List<NoSqlDriverProvider> listByCategory(NoSqlCategory category) {
        return providers.values().stream()
            .filter(p -> p.getCategory() == category)
            .toList();
    }
    
    public boolean hasProvider(String driverId) {
        return providers.containsKey(driverId);
    }
    
    public int count() {
        return providers.size();
    }
}
