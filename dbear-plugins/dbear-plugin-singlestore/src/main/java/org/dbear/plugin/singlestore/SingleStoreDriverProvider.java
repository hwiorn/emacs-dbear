package org.dbear.plugin.singlestore;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class SingleStoreDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "singlestore";
    }

    @Override
    public String getDriverName() {
        return "SingleStore";
    }

    @Override
    public String getDriverClassName() {
        return "com.singlestore.jdbc.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:singlestore://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 3306;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:singlestore://localhost:3306/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.singlestore:singlestore-jdbc-client:RELEASE[1.2.0]"
        };
    }
}
