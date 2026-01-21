package org.dbear.plugin.mongodb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class MongodbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "mongodb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("mongodb")
            .name("Mongodb")
            .driverClass("com.mongodb.jdbc.MongoDriver")
            .defaultPort(27017)
            .urlTemplate("jdbc:mongodb://{host}:{port}/{database}")
            .sampleUrl("jdbc:mongodb://localhost:27017/mydb")
            .category("NoSQL")
            .supportsSchemas(true)
            .supportsCatalogs(false)
            .build();
    }

    @Override
    public String buildJdbcUrl(Map<String, String> params) {
        DriverInfo info = getDriverInfo();
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(info.getDefaultPort()));
        String database = params.getOrDefault("database", info.getDefaultDatabase());
        
        return info.getUrlTemplate()
            .replace("{host}", host)
            .replace("{port}", port)
            .replace("{database}", database);
    }
}
