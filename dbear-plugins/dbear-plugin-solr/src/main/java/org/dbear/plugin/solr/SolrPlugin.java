package org.dbear.plugin.solr;

import org.pf4j.Plugin;

public class SolrPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("Apache Solr plugin started");
    }

    @Override
    public void stop() {
        log.debug("Apache Solr plugin stopped");
    }
}
