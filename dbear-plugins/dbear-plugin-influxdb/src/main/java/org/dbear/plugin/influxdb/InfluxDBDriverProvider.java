package org.dbear.plugin.influxdb;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class InfluxDBDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "influxdb";
    }

    @Override
    public String getDriverName() {
        return "InfluxDB";
    }

    @Override
    public String getDriverClassName() {
        return "net.suteren.jdbc.influxdb.InfluxDbDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:influxdb://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 8086;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:influxdb://localhost:8086/mydb";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "net.suteren.jdbc.influxdb:influxdb-jdbc:RELEASE[0.3.0]"
        };
    }
}
