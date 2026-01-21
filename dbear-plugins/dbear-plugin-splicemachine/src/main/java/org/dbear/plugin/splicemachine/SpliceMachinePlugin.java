package org.dbear.plugin.splicemachine;

import org.pf4j.Plugin;

public class SpliceMachinePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Splice Machine plugin started");
    }

    @Override
    public void stop() {
        log.debug("Splice Machine plugin stopped");
    }
}
