package org.dbear.plugin.databend;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class DatabendPlugin extends Plugin {

    public DatabendPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class DatabendDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "databend";
        }

        @Override
        public String getName() {
            return "Databend";
        }

        @Override
        public String getDescription() {
            return "Databend cloud-native data warehouse plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("databend", "databend-cloud");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new DatabendDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new DatabendMetadataProvider();
        }
    }
}
