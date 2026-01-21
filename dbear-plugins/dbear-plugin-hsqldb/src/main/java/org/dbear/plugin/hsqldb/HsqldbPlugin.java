package org.dbear.plugin.hsqldb;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class HsqldbPlugin extends Plugin {

    public HsqldbPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class HsqldbDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "hsqldb";
        }

        @Override
        public String getName() {
            return "HyperSQL (HSQLDB)";
        }

        @Override
        public String getDescription() {
            return "HyperSQL (HSQLDB) embedded database plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("hsqldb", "hypersql", "hsql");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new HsqldbDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new HsqldbMetadataProvider();
        }
    }
}
