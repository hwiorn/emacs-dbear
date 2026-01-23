package org.dbear.turso;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class TursoPlugin extends Plugin {
    
    public TursoPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Override
    public void start() {
        log.info("Turso/LibSQL plugin started");
    }
    
    @Override
    public void stop() {
        log.info("Turso/LibSQL plugin stopped");
    }
}
