package org.dbear.plugin.db2i;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class DB2iPlugin extends Plugin {

    public DB2iPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class DB2iDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "db2i";
        }

        @Override
        public String getName() {
            return "IBM DB2 for iSeries";
        }

        @Override
        public String getDescription() {
            return "IBM DB2 for iSeries (AS/400) database plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("db2i", "db2-iseries", "as400", "ibmi");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new DB2iDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new DB2iMetadataProvider();
        }
    }
}
