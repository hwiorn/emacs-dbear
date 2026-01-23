package org.dbear.ignite;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class IgnitePlugin extends Plugin {
    public IgnitePlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Apache Ignite plugin started"); }
    @Override public void stop() { log.info("Apache Ignite plugin stopped"); }
}
