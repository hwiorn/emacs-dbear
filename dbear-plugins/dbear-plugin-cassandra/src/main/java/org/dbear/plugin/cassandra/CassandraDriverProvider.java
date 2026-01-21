package org.dbear.plugin.cassandra;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class CassandraDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "cassandra";
    }

    @Override
    public String getDriverName() {
        return "Apache Cassandra";
    }

    @Override
    public String getDriverClassName() {
        return "com.simba.cassandra.jdbc42.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:cassandra://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 9042;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:cassandra://localhost:9042/system";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.ing.data:cassandra-jdbc-wrapper:RELEASE[4.11.1]"
        };
    }
}
