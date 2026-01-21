package org.dbear.plugin.redis;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class RedisDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "redis";
    }

    @Override
    public String getDriverName() {
        return "Redis";
    }

    @Override
    public String getDriverClassName() {
        return "com.redis.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:redis://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 6379;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:redis://localhost:6379/0";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.redis:redis-jdbc:RELEASE[1.0.0]"
        };
    }
}
