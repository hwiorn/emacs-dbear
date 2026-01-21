package org.dbear.plugin.druid;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class DruidDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "druid";
    }

    @Override
    public String getDriverName() {
        return "Apache Druid";
    }

    @Override
    public String getDriverClassName() {
        return "org.apache.calcite.avatica.remote.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:avatica:remote:url=http://{host}:{port}/druid/v2/sql/avatica/";
    }

    @Override
    public int getDefaultPort() {
        return 8888;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:avatica:remote:url=http://localhost:8888/druid/v2/sql/avatica/";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.apache.calcite.avatica:avatica-core:RELEASE[1.24.0]"
        };
    }
}
