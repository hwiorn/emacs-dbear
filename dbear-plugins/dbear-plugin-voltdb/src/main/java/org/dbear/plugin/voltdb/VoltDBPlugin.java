package org.dbear.plugin.voltdb;

import org.pf4j.Plugin;

public class VoltDBPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("VoltDB plugin started");
    }

    @Override
    public void stop() {
        log.debug("VoltDB plugin stopped");
    }
}
