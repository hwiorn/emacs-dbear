package org.dbear.plugin.tdengine;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class TDengineDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "tdengine";
    }

    @Override
    public String getDriverName() {
        return "TDengine";
    }

    @Override
    public String getDriverClassName() {
        return "com.taosdata.jdbc.TSDBDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:TAOS://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 6030;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:TAOS://localhost:6030/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.taosdata.jdbc:taos-jdbcdriver:RELEASE[3.2.7]"
        };
    }
}
