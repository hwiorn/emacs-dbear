package org.dbear.plugin.gaussdb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class GaussDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "gaussdb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.postgresql.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.postgresql:postgresql:42.7.1"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:postgresql://localhost:5432/postgres";
    }
    
    @Override
    public int getDefaultPort() {
        return 5432;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("sslmode", "prefer");
        props.setProperty("ApplicationName", "DBear");
        return props;
    }
    
    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }
    
    @Override
    public boolean acceptsUrl(String jdbcUrl) {
        if (jdbcUrl == null) return false;
        return jdbcUrl.startsWith("jdbc:postgresql:") && 
               (jdbcUrl.toLowerCase().contains("gaussdb") || 
                jdbcUrl.toLowerCase().contains("opengauss"));
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
