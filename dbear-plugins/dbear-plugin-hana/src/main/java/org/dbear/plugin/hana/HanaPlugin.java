package org.dbear.plugin.hana;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;
import java.util.Arrays;
import java.util.List;

public class HanaPlugin extends Plugin {
    public HanaPlugin(PluginWrapper wrapper) { super(wrapper); }
    @Extension
    public static class HanaDatabasePlugin implements DatabasePlugin {
        @Override public String getId() { return "hana"; }
        @Override public String getName() { return "SAP HANA"; }
        @Override public String getDescription() { return "SAP HANA in-memory database plugin"; }
        @Override public String getVersion() { return "1.0.0"; }
        @Override public List<String> getSupportedDatabaseTypes() { return Arrays.asList("hana", "sap-hana", "hanadb"); }
        @Override public DriverProvider getDriverProvider() { return new HanaDriverProvider(); }
        @Override public MetadataProvider getMetadataProvider() { return new HanaMetadataProvider(); }
    }
}
