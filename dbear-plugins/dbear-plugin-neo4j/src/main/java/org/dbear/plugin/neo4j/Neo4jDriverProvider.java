package org.dbear.plugin.neo4j;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class Neo4jDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "neo4j";
    }

    @Override
    public String getDriverName() {
        return "Neo4j";
    }

    @Override
    public String getDriverClassName() {
        return "org.neo4j.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:neo4j:bolt://{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 7687;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:neo4j:bolt://localhost:7687";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.neo4j:neo4j-jdbc-driver:RELEASE[6.0.0]"
        };
    }
}
