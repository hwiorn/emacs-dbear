package org.dbear.plugin.aerospike;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class AerospikeDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "aerospike";
    }

    @Override
    public String getDriverName() {
        return "Aerospike";
    }

    @Override
    public String getDriverClassName() {
        return "com.aerospike.jdbc.AerospikeDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:aerospike://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 3000;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:aerospike://localhost:3000/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.aerospike:aerospike-jdbc:RELEASE[1.8.0]"
        };
    }
}
