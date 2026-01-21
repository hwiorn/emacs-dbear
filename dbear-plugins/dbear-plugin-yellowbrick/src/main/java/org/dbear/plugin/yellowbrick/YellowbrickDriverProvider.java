package org.dbear.plugin.yellowbrick;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class YellowbrickDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "yellowbrick";
    }

    @Override
    public String getDriverName() {
        return "Yellowbrick";
    }

    @Override
    public String getDriverClassName() {
        return "com.yellowbrick.jdbc.YBDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:yellowbrick://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 5432;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:yellowbrick://localhost:5432/yellowbrick";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.yellowbrick:yellowbrick-jdbc:RELEASE[2.0.0]"
        };
    }
}
