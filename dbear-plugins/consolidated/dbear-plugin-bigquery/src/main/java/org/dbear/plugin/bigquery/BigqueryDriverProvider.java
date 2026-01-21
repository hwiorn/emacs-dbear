package org.dbear.plugin.bigquery;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class BigqueryDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "bigquery";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("bigquery")
            .name("Bigquery")
            .driverClass("com.simba.googlebigquery.jdbc.Driver")
            .defaultPort(443)
            .urlTemplate("jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId={database}")
            .sampleUrl("jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId=mydb")
            .category("Cloud")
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
