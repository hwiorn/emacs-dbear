package org.dbear.plugin.kingbase;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class KingbasePlugin extends Plugin {

    public KingbasePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class KingbaseDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "kingbase";
        }

        @Override
        public String getName() {
            return "Kingbase ES";
        }

        @Override
        public String getDescription() {
            return "Kingbase ES database plugin - PostgreSQL-compatible Chinese database";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("kingbase", "kingbase8", "kingbasees");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new KingbaseDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new KingbaseMetadataProvider();
        }
    }
}
