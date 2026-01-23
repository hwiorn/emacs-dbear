package org.dbear.dragonfly;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class DragonflyPlugin extends Plugin {
    public DragonflyPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("DragonflyDB plugin started"); }
    @Override public void stop() { log.info("DragonflyDB plugin stopped"); }
}
