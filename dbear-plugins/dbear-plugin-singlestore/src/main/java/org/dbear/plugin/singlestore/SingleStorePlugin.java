package org.dbear.plugin.singlestore;

import org.pf4j.Plugin;

public class SingleStorePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("SingleStore plugin started");
    }

    @Override
    public void stop() {
        log.debug("SingleStore plugin stopped");
    }
}
