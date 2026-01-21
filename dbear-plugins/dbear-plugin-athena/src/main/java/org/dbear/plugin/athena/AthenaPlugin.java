package org.dbear.plugin.athena;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class AthenaPlugin extends Plugin {

    public AthenaPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class AthenaDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "athena";
        }

        @Override
        public String getName() {
            return "Amazon Athena";
        }

        @Override
        public String getDescription() {
            return "Amazon Athena serverless query service plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("athena", "aws-athena", "amazon-athena");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new AthenaDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new AthenaMetadataProvider();
        }
    }
}
