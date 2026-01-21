package org.dbear.plugin.phoenix;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class PhoenixPlugin extends Plugin {

    public PhoenixPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class PhoenixDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "phoenix";
        }

        @Override
        public String getName() {
            return "Apache Phoenix";
        }

        @Override
        public String getDescription() {
            return "Apache Phoenix plugin - SQL layer for HBase";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("phoenix", "apache-phoenix", "hbase-phoenix");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new PhoenixDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new PhoenixMetadataProvider();
        }
    }
}
