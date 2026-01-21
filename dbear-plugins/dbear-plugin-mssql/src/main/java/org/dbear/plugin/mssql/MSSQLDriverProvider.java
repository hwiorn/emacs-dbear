package org.dbear.plugin.mssql;

import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MavenArtifact;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.List;
import java.util.Map;

public class MSSQLDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(MSSQLDriverProvider.class);
    
    private static final String DRIVER_CLASS = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "com.microsoft.sqlserver", "mssql-jdbc", "12.4.2.jre11"
    );
    
    @Override
    public String getDriverId() {
        return "mssql";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:sqlserver://{host}:{port};databaseName={database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 1433;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "master";
    }
    
    @Override
    public String getDefaultUser() {
        return "sa";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("SQL Server driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("SQL Server driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded SQL Server driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, Object> getDefaultProperties() {
        return Map.of(
            "loginTimeout", "20",
            "socketTimeout", "0",
            "encrypt", "false",
            "trustServerCertificate", "true",
            "applicationName", "DBear"
        );
    }
}
