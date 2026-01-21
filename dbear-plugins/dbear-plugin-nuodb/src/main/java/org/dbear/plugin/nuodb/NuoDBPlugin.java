package org.dbear.plugin.nuodb;

import org.pf4j.Plugin;

public class NuoDBPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("NuoDB plugin started");
    }

    @Override
    public void stop() {
        log.debug("NuoDB plugin stopped");
    }
}
