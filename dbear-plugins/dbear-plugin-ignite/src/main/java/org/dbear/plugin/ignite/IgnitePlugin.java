package org.dbear.plugin.ignite;

import org.pf4j.Plugin;

public class IgnitePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Ignite plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Ignite plugin stopped");
    }
}
