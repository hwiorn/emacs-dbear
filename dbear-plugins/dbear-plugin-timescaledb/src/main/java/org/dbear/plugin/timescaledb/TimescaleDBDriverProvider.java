package org.dbear.plugin.timescaledb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class TimescaleDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "timescaledb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.postgresql.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of("maven:org.postgresql:postgresql:42.7.1");
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:postgresql://localhost:5432/tsdb";
    }
    
    @Override
    public int getDefaultPort() {
        return 5432;
    }
    
    @Override
    public Properties getDefaultProperties() {
        return new Properties();
    }
    
    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }
    
    @Override
    public boolean acceptsUrl(String jdbcUrl) {
        return false;
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
