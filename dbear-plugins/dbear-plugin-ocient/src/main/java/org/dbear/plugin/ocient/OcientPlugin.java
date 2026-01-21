package org.dbear.plugin.ocient;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class OcientPlugin extends Plugin {

    public OcientPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class OcientDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "ocient";
        }

        @Override
        public String getName() {
            return "Ocient";
        }

        @Override
        public String getDescription() {
            return "Ocient hyperscale analytics database plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("ocient", "ocient-hyperscale");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new OcientDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new OcientMetadataProvider();
        }
    }
}
