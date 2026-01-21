package org.dbear.plugin.vertica;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;
import java.util.Arrays;
import java.util.List;

public class VerticaPlugin extends Plugin {
    public VerticaPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Extension
    public static class VerticaDatabasePlugin implements DatabasePlugin {
        @Override public String getId() { return "vertica"; }
        @Override public String getName() { return "Vertica"; }
        @Override public String getDescription() { return "Vertica analytics database plugin"; }
        @Override public String getVersion() { return "1.0.0"; }
        @Override public List<String> getSupportedDatabaseTypes() { return Arrays.asList("vertica", "hp-vertica"); }
        @Override public DriverProvider getDriverProvider() { return new VerticaDriverProvider(); }
        @Override public MetadataProvider getMetadataProvider() { return new VerticaMetadataProvider(); }
    }
}
