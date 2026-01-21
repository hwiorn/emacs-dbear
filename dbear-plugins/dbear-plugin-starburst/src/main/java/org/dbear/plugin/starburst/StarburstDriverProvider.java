package org.dbear.plugin.starburst;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class StarburstDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "starburst";
    }

    @Override
    public String getDriverName() {
        return "Starburst";
    }

    @Override
    public String getDriverClassName() {
        return "io.trino.jdbc.TrinoDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:trino://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 443;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:trino://localhost:443/hive";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "io.trino:trino-jdbc:RELEASE[435]"
        };
    }
}
