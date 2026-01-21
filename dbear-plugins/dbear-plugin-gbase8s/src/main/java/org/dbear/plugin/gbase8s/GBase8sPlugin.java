package org.dbear.plugin.gbase8s;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class GBase8sPlugin extends Plugin {

    public GBase8sPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class GBase8sDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "gbase8s";
        }

        @Override
        public String getName() {
            return "GBase 8s";
        }

        @Override
        public String getDescription() {
            return "GBase 8s database plugin - Informix-compatible Chinese database";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("gbase8s", "gbasedbt", "gbase-8s");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new GBase8sDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new GBase8sMetadataProvider();
        }
    }
}
