package org.dbear.plugin.pinot;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class PinotDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "pinot";
    }

    @Override
    public String getDriverName() {
        return "Apache Pinot";
    }

    @Override
    public String getDriverClassName() {
        return "org.apache.pinot.client.PinotDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:pinot://{host}:{port}";
    }

    @Override
    public int getDefaultPort() {
        return 9000;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:pinot://localhost:9000";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.apache.pinot:pinot-jdbc-client:RELEASE[1.0.0]"
        };
    }
}
