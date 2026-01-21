package org.dbear.plugin.cassandra;

import org.pf4j.Plugin;

public class CassandraPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Cassandra plugin started");
    }

    @Override
    public void stop() {
        log.debug("Cassandra plugin stopped");
    }
}
