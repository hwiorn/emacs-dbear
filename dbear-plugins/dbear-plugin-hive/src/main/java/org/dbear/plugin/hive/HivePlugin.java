package org.dbear.plugin.hive;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class HivePlugin extends Plugin {

    public HivePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class HiveDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "hive";
        }

        @Override
        public String getName() {
            return "Apache Hive";
        }

        @Override
        public String getDescription() {
            return "Apache Hive data warehouse plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("hive", "hive2", "apache-hive", "hiveserver2");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new HiveDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new HiveMetadataProvider();
        }
    }
}
