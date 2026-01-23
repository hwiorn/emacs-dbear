package org.dbear.qdrant;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

public class QdrantPlugin extends Plugin {
    public QdrantPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Override public void start() { log.info("Qdrant plugin started"); }
    @Override public void stop() { log.info("Qdrant plugin stopped"); }
}
