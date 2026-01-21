package org.dbear.plugin.ignite;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class IgniteDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "ignite";
    }

    @Override
    public String getDriverName() {
        return "Apache Ignite";
    }

    @Override
    public String getDriverClassName() {
        return "org.apache.ignite.IgniteJdbcThinDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:ignite:thin://{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 10800;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:ignite:thin://localhost:10800";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.apache.ignite:ignite-core:RELEASE[2.16.0]"
        };
    }
}
