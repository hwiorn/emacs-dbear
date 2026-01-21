package org.dbear.plugin.druid;

import org.pf4j.Plugin;

public class DruidPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Druid plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Druid plugin stopped");
    }
}
