package org.dbear.kvrocks;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class KvrocksPlugin extends Plugin {
    public KvrocksPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Apache Kvrocks plugin started"); }
    @Override public void stop() { log.info("Apache Kvrocks plugin stopped"); }
}
