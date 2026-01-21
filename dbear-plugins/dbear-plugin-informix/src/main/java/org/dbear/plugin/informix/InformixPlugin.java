package org.dbear.plugin.informix;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;
import java.util.Arrays;
import java.util.List;

public class InformixPlugin extends Plugin {
    public InformixPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Extension
    public static class InformixDatabasePlugin implements DatabasePlugin {
        @Override public String getId() { return "informix"; }
        @Override public String getName() { return "IBM Informix"; }
        @Override public String getDescription() { return "IBM Informix database plugin"; }
        @Override public String getVersion() { return "1.0.0"; }
        @Override public List<String> getSupportedDatabaseTypes() { return Arrays.asList("informix", "informix-sqli", "ids"); }
        @Override public DriverProvider getDriverProvider() { return new InformixDriverProvider(); }
        @Override public MetadataProvider getMetadataProvider() { return new InformixMetadataProvider(); }
    }
}
