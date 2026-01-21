package org.dbear.plugin.questdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class QuestDBDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "questdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("questdb")
            .name("QuestDB")
            .driverClass("io.questdb.jdbc.QuestDBDriver")
            .defaultPort(8812)
            .urlTemplate("jdbc:questdb://{host}:{port}/{database}")
            .sampleUrl("jdbc:questdb://localhost:8812/mydb")
            .category("TimeSeries")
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
