package org.dbear.plugin.couchbase;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class CouchbaseDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "couchbase";
    }

    @Override
    public String getDriverName() {
        return "Couchbase";
    }

    @Override
    public String getDriverClassName() {
        return "com.couchbase.client.jdbc.CouchbaseDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:couchbase://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 8091;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:couchbase://localhost:8091/default";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.couchbase.client:couchbase-jdbc-driver:RELEASE[1.0.0]"
        };
    }
}
