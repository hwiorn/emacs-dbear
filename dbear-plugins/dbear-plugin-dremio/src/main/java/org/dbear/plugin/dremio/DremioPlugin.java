package org.dbear.plugin.dremio;

import org.pf4j.Plugin;

public class DremioPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Dremio plugin started");
    }

    @Override
    public void stop() {
        log.debug("Dremio plugin stopped");
    }
}
