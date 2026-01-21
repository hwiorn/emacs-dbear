package org.dbear.plugin.netezza;

import org.pf4j.Plugin;

public class NetezzaPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Netezza plugin started");
    }

    @Override
    public void stop() {
        log.debug("Netezza plugin stopped");
    }
}
