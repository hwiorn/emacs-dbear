package org.dbear.mongodb;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class MongoDbPlugin extends Plugin {
    
    public MongoDbPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("MongoDB plugin started");
    }
    
    @Override
    public void stop() {
        log.info("MongoDB plugin stopped");
    }
}
