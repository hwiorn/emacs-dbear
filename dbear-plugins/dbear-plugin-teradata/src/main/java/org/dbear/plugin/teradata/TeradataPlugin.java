package org.dbear.plugin.teradata;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;
import java.util.Arrays;
import java.util.List;

public class TeradataPlugin extends Plugin {
    public TeradataPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Extension
    public static class TeradataDatabasePlugin implements DatabasePlugin {
        @Override public String getId() { return "teradata"; }
        @Override public String getName() { return "Teradata"; }
        @Override public String getDescription() { return "Teradata data warehouse plugin"; }
        @Override public String getVersion() { return "1.0.0"; }
        @Override public List<String> getSupportedDatabaseTypes() { return Arrays.asList("teradata", "tera"); }
        @Override public DriverProvider getDriverProvider() { return new TeradataDriverProvider(); }
        @Override public MetadataProvider getMetadataProvider() { return new TeradataMetadataProvider(); }
    }
}
