package org.dbear.plugin.dremio;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class DremioDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "dremio";
    }

    @Override
    public String getDriverName() {
        return "Dremio";
    }

    @Override
    public String getDriverClassName() {
        return "com.dremio.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:dremio:direct={host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 31010;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:dremio:direct=localhost:31010";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.dremio.distribution:dremio-jdbc-driver:RELEASE[24.0.0]"
        };
    }
}
