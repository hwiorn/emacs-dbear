package org.dbear.plugin.generic;

import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MavenArtifact;

import java.nio.file.Path;
import java.sql.Driver;
import java.util.Collections;
import java.util.List;

public class GenericDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "generic";
    }
    
    @Override
    public String getDriverClass() {
        return "";
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:{driver}://{host}:{port}/{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 0;
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return Collections.emptyList();
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        throw new UnsupportedOperationException(
            "Generic plugin does not provide a driver. " +
            "Use a database-specific plugin or load the driver manually."
        );
    }
}
