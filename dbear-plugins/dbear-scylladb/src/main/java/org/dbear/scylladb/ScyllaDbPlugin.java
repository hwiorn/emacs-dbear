package org.dbear.scylladb;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class ScyllaDbPlugin extends Plugin {
    
    public ScyllaDbPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("ScyllaDB plugin started");
    }
    
    @Override
    public void stop() {
        log.info("ScyllaDB plugin stopped");
    }
}
