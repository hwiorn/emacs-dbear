package org.dbear.plugin.kylin;

import org.pf4j.Plugin;

public class KylinPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Kylin plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Kylin plugin stopped");
    }
}
