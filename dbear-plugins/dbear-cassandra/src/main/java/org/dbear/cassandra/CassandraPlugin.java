package org.dbear.cassandra;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class CassandraPlugin extends Plugin {
    
    public CassandraPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("Cassandra plugin started");
    }
    
    @Override
    public void stop() {
        log.info("Cassandra plugin stopped");
    }
}
