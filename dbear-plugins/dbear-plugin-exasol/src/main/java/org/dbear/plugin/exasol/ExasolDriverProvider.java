package org.dbear.plugin.exasol;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class ExasolDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "exasol";
    }

    @Override
    public String getDriverName() {
        return "Exasol";
    }

    @Override
    public String getDriverClassName() {
        return "com.exasol.jdbc.EXADriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:exa:{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 8563;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:exa:localhost:8563";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.exasol:exasol-jdbc:RELEASE[7.1.20]"
        };
    }
}
