package org.dbear.plugin.influxdb;

import org.pf4j.Plugin;

public class InfluxDBPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("InfluxDB plugin started");
    }

    @Override
    public void stop() {
        log.debug("InfluxDB plugin stopped");
    }
}
