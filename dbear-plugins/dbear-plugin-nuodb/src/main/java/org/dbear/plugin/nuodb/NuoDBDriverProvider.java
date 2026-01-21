package org.dbear.plugin.nuodb;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class NuoDBDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "nuodb";
    }

    @Override
    public String getDriverName() {
        return "NuoDB";
    }

    @Override
    public String getDriverClassName() {
        return "com.nuodb.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:com.nuodb://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 48004;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:com.nuodb://localhost:48004/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.nuodb.jdbc:nuodb-jdbc:RELEASE[24.1.0]"
        };
    }
}
