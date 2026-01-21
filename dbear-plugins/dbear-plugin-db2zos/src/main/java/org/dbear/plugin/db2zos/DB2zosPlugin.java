package org.dbear.plugin.db2zos;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.util.Arrays;
import java.util.List;

public class DB2zosPlugin extends Plugin {

    public DB2zosPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Extension
    public static class DB2zosDatabasePlugin implements DatabasePlugin {

        @Override
        public String getId() {
            return "db2zos";
        }

        @Override
        public String getName() {
            return "IBM DB2 for z/OS";
        }

        @Override
        public String getDescription() {
            return "IBM DB2 for z/OS (mainframe) database plugin";
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public List<String> getSupportedDatabaseTypes() {
            return Arrays.asList("db2zos", "db2-zos", "db2-mainframe", "zos");
        }

        @Override
        public DriverProvider getDriverProvider() {
            return new DB2zosDriverProvider();
        }

        @Override
        public MetadataProvider getMetadataProvider() {
            return new DB2zosMetadataProvider();
        }
    }
}
