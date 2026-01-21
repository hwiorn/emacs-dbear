package org.dbear.plugin.neo4j;

import org.pf4j.Plugin;

public class Neo4jPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Neo4j plugin started");
    }

    @Override
    public void stop() {
        log.debug("Neo4j plugin stopped");
    }
}
