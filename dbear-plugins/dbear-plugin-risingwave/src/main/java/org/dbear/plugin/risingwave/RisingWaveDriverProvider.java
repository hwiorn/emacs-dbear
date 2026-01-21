package org.dbear.plugin.risingwave;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class RisingWaveDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "risingwave";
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
        return "jdbc:postgresql://localhost:4566/dev";
    }
    
    @Override
    public int getDefaultPort() {
        return 4566;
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
               (jdbcUrl.contains(":4566") || jdbcUrl.toLowerCase().contains("risingwave"));
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
