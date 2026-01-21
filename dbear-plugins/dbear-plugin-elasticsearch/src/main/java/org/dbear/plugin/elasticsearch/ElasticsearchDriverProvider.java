package org.dbear.plugin.elasticsearch;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class ElasticsearchDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "elasticsearch";
    }

    @Override
    public String getDriverName() {
        return "Elasticsearch";
    }

    @Override
    public String getDriverClassName() {
        return "org.elasticsearch.xpack.sql.jdbc.EsDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:es://{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 9200;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:es://localhost:9200";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.elasticsearch.plugin:x-pack-sql-jdbc:RELEASE[8.11.0]"
        };
    }
}
