package org.dbear.plugin.kylin;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class KylinDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "kylin";
    }

    @Override
    public String getDriverName() {
        return "Apache Kylin";
    }

    @Override
    public String getDriverClassName() {
        return "org.apache.kylin.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:kylin://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 7070;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:kylin://localhost:7070/learn_kylin";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.apache.kylin:kylin-jdbc:RELEASE[5.0.0]"
        };
    }
}
