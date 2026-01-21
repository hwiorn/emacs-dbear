package org.dbear.plugin.pinot;

import org.pf4j.Plugin;

public class PinotPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Pinot plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Pinot plugin stopped");
    }
}
