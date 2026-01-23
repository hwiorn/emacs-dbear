package org.dbear.milvus;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class MilvusPlugin extends Plugin {
    public MilvusPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Milvus plugin started"); }
    @Override public void stop() { log.info("Milvus plugin stopped"); }
}
