package org.dbear.redis;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class RedisPlugin extends Plugin {
    
    public RedisPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("Redis plugin started");
    }
    
    @Override
    public void stop() {
        log.info("Redis plugin stopped");
    }
}
