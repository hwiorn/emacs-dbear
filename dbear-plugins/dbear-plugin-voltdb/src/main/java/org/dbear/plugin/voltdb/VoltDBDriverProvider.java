package org.dbear.plugin.voltdb;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class VoltDBDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "voltdb";
    }

    @Override
    public String getDriverName() {
        return "VoltDB";
    }

    @Override
    public String getDriverClassName() {
        return "org.voltdb.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:voltdb://{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 21212;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:voltdb://localhost:21212";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.voltdb:voltdbclient:RELEASE[13.0]"
        };
    }
}
