package org.dbear.keydb;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class KeyDbPlugin extends Plugin {
    
    public KeyDbPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("KeyDB plugin started");
    }
    
    @Override
    public void stop() {
        log.info("KeyDB plugin stopped");
    }
}
