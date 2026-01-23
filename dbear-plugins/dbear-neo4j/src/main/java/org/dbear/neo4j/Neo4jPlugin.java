package org.dbear.neo4j;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class Neo4jPlugin extends Plugin {
    
    public Neo4jPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("Neo4j plugin started");
    }
    
    @Override
    public void stop() {
        log.info("Neo4j plugin stopped");
    }
}
