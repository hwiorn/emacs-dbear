package org.dbear.plugin.tdengine;

import org.pf4j.Plugin;

public class TDenginePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("TDengine plugin started");
    }

    @Override
    public void stop() {
        log.debug("TDengine plugin stopped");
    }
}
