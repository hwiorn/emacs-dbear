package org.dbear.hazelcast;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class HazelcastPlugin extends Plugin {
    public HazelcastPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Hazelcast plugin started"); }
    @Override public void stop() { log.info("Hazelcast plugin stopped"); }
}
