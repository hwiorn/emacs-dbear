package org.dbear.plugin.trino;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class TrinoPlugin extends Plugin {

    public TrinoPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class TrinoDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "trino";
        }

        @Override
        public String getName() {
            return "Trino";
        }

        @Override
        public String getDescription() {
            return "Trino (formerly Presto SQL) distributed query engine plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("trino", "presto", "prestosql", "prestodb");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new TrinoDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new TrinoMetadataProvider();
        }
    }
}
