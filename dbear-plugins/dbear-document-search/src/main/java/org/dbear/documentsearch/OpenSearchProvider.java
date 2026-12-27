package org.dbear.documentsearch;

import org.pf4j.Extension;

@Extension
public final class OpenSearchProvider extends SearchProvider {
    @Override
    public String getDriverId() { return "opensearch-doc"; }

    @Override
    public String getDriverName() { return "OpenSearch (Documents)"; }
}
