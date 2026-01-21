package org.dbear.plugin.denodo;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class DenodoPlugin extends Plugin {

    public DenodoPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class DenodoDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "denodo";
        }

        @Override
        public String getName() {
            return "Denodo";
        }

        @Override
        public String getDescription() {
            return "Denodo data virtualization platform plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("denodo", "denodo-vdp", "vdb");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new DenodoDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new DenodoMetadataProvider();
        }
    }
}
