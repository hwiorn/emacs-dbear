package org.dbear.plugin.redis;

import org.pf4j.Plugin;

public class RedisPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Redis plugin started");
    }

    @Override
    public void stop() {
        log.debug("Redis plugin stopped");
    }
}
