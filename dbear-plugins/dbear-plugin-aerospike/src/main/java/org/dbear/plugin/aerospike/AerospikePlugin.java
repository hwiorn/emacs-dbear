package org.dbear.plugin.aerospike;

import org.pf4j.Plugin;

public class AerospikePlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Aerospike plugin started");
    }

    @Override
    public void stop() {
        log.debug("Aerospike plugin stopped");
    }
}
