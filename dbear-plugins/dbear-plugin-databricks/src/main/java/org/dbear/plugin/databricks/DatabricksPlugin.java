package org.dbear.plugin.databricks;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class DatabricksPlugin extends Plugin {

    public DatabricksPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class DatabricksDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "databricks";
        }

        @Override
        public String getName() {
            return "Databricks";
        }

        @Override
        public String getDescription() {
            return "Databricks lakehouse platform plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("databricks", "databricks-sql", "spark-sql", "delta-lake");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new DatabricksDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new DatabricksMetadataProvider();
        }
    }
}
