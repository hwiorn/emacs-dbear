package org.dbear.plugin.netezza;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class NetezzaDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "netezza";
    }

    @Override
    public String getDriverName() {
        return "IBM Netezza";
    }

    @Override
    public String getDriverClassName() {
        return "org.netezza.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:netezza://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 5480;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:netezza://localhost:5480/SYSTEM";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.ibm.netezza:nzjdbc:RELEASE"
        };
    }
}
