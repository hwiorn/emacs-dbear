package org.dbear.plugin.firebird;

import org.dbear.plugin.api.DatabasePlugin;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;
import java.util.Arrays;
import java.util.List;

public class FirebirdPlugin extends Plugin {
    public FirebirdPlugin(PluginWrapper wrapper) { super(wrapper); }

    @Extension
    public static class FirebirdDatabasePlugin implements DatabasePlugin {
        @Override public String getId() { return "firebird"; }
        @Override public String getName() { return "Firebird"; }
        @Override public String getDescription() { return "Firebird database plugin"; }
        @Override public String getVersion() { return "1.0.0"; }
        @Override public List<String> getSupportedDatabaseTypes() { return Arrays.asList("firebird", "interbase"); }
        @Override public DriverProvider getDriverProvider() { return new FirebirdDriverProvider(); }
        @Override public MetadataProvider getMetadataProvider() { return new FirebirdMetadataProvider(); }
    }
}
