package org.dbear.garnet;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class GarnetPlugin extends Plugin {
    public GarnetPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Microsoft Garnet plugin started"); }
    @Override public void stop() { log.info("Microsoft Garnet plugin stopped"); }
}
