package org.dbear.plugin.elasticsearch;

import org.pf4j.Plugin;

public class ElasticsearchPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Elasticsearch plugin started");
    }

    @Override
    public void stop() {
        log.debug("Elasticsearch plugin stopped");
    }
}
