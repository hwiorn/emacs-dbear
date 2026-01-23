package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.MavenArtifact;

import java.util.List;
import java.util.Map;

public abstract class RedisCompatibleProvider implements KeyValueProvider {
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("redis.clients", "jedis", "5.2.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 6379;
    }
    
    @Override
    public String getUrlTemplate() {
        return getDriverId() + "://{host}:{port}";
    }
}
