package org.dbear.valkey;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class ValkeyPlugin extends Plugin {
    
    public ValkeyPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("Valkey plugin started");
    }
    
    @Override
    public void stop() {
        log.info("Valkey plugin stopped");
    }
}
