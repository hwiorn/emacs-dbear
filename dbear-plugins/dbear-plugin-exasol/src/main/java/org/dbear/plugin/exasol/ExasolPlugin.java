package org.dbear.plugin.exasol;

import org.pf4j.Plugin;

public class ExasolPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Exasol plugin started");
    }

    @Override
    public void stop() {
        log.debug("Exasol plugin stopped");
    }
}
