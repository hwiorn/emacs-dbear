package org.dbear.plugin.firebolt;

import org.pf4j.Plugin;

public class FireboltPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Firebolt plugin started");
    }

    @Override
    public void stop() {
        log.debug("Firebolt plugin stopped");
    }
}
