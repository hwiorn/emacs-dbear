package org.dbear.plugin.yellowbrick;

import org.pf4j.Plugin;

public class YellowbrickPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Yellowbrick plugin started");
    }

    @Override
    public void stop() {
        log.debug("Yellowbrick plugin stopped");
    }
}
