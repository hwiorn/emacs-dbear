package org.dbear.documentsearch;

import org.pf4j.Extension;

@Extension
public final class ElasticsearchProvider extends SearchProvider {
    @Override
    public String getDriverId() { return "elasticsearch-doc"; }

    @Override
    public String getDriverName() { return "Elasticsearch (Documents)"; }
}
