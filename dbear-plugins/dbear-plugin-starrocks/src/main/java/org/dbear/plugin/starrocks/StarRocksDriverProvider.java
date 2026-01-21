package org.dbear.plugin.starrocks;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class StarRocksDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "starrocks";
    }

    @Override
    public String getDriverName() {
        return "StarRocks";
    }

    @Override
    public String getDriverClassName() {
        return "com.mysql.cj.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:mysql://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 9030;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:mysql://localhost:9030/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.mysql:mysql-connector-j:RELEASE[8.2.0]"
        };
    }
}
