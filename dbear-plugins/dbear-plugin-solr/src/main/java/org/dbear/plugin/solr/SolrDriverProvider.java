package org.dbear.plugin.solr;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class SolrDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "solr";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("solr")
            .name("Solr")
            .driverClass("org.apache.solr.client.solrj.io.sql.DriverImpl")
            .defaultPort(8983)
            .urlTemplate("jdbc:solr://{host}:{port}")
            .sampleUrl("jdbc:solr://localhost:8983")
            .category("Search")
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
