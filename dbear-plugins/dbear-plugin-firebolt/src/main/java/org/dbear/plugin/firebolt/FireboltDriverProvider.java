package org.dbear.plugin.firebolt;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class FireboltDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "firebolt";
    }

    @Override
    public String getDriverName() {
        return "Firebolt";
    }

    @Override
    public String getDriverClassName() {
        return "com.firebolt.FireboltDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:firebolt://{host}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 443;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:firebolt://api.app.firebolt.io/mydb";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.firebolt:firebolt-jdbc:RELEASE[3.0.0]"
        };
    }
}
