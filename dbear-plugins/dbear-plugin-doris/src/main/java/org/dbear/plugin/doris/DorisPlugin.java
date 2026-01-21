package org.dbear.plugin.doris;

import org.pf4j.Plugin;

public class DorisPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Doris plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Doris plugin stopped");
    }
}
