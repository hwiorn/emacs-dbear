package org.dbear.plugin.starburst;

import org.pf4j.Plugin;

public class StarburstPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Starburst plugin started");
    }

    @Override
    public void stop() {
        log.debug("Starburst plugin stopped");
    }
}
