package org.dbear.plugin.splicemachine;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class SpliceMachineDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "splicemachine";
    }

    @Override
    public String getDriverName() {
        return "Splice Machine";
    }

    @Override
    public String getDriverClassName() {
        return "com.splicemachine.db.jdbc.ClientDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:splice://{host}:{port}/splicedb";
    }

    @Override
    public int getDefaultPort() {
        return 1527;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:splice://localhost:1527/splicedb";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "com.splicemachine:db-client:RELEASE[3.1.0]"
        };
    }
}
