package org.dbear.plugin.solr;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class SolrDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "solr";
    }

    @Override
    public String getDriverName() {
        return "Apache Solr";
    }

    @Override
    public String getDriverClassName() {
        return "org.apache.solr.client.solrj.io.sql.DriverImpl";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:solr://{host}:{port}?collection={database}";
    }

    @Override
    public int getDefaultPort() {
        return 8983;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:solr://localhost:8983?collection=myCollection";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.apache.solr:solr-solrj:RELEASE[9.4.0]"
        };
    }
}
