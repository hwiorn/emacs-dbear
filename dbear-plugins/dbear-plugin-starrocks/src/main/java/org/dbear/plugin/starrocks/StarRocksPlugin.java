package org.dbear.plugin.starrocks;

import org.pf4j.Plugin;

public class StarRocksPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("StarRocks plugin started");
    }

    @Override
    public void stop() {
        log.debug("StarRocks plugin stopped");
    }
}
