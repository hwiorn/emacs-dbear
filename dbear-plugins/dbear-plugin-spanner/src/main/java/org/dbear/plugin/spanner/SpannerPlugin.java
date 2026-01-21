package org.dbear.plugin.spanner;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class SpannerPlugin extends Plugin {

    public SpannerPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class SpannerDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "spanner";
        }

        @Override
        public String getName() {
            return "Google Cloud Spanner";
        }

        @Override
        public String getDescription() {
            return "Google Cloud Spanner globally distributed database plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("spanner", "cloudspanner", "google-spanner");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new SpannerDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new SpannerMetadataProvider();
        }
    }
}
