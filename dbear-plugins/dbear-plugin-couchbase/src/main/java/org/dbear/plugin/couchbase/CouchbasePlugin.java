package org.dbear.plugin.couchbase;

import org.pf4j.Plugin;

public class CouchbasePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Couchbase plugin started");
    }

    @Override
    public void stop() {
        log.debug("Couchbase plugin stopped");
    }
}
