package org.dbear.plugin.mongodb;

import org.pf4j.Plugin;

public class MongoDBPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("MongoDB plugin started");
    }

    @Override
    public void stop() {
        log.debug("MongoDB plugin stopped");
    }
}
