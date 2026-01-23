package org.dbear.datastax;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class DataStaxPlugin extends Plugin {
    
    public DataStaxPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("DataStax Astra plugin started");
    }
    
    @Override
    public void stop() {
        log.info("DataStax Astra plugin stopped");
    }
}
