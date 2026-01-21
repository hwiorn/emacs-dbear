package org.dbear.plugin.duckdb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class DuckDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "duckdb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.duckdb.DuckDBDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.duckdb:duckdb_jdbc:0.10.0"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:duckdb:";
    }
    
    @Override
    public int getDefaultPort() {
        return 0;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("threads", "4");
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
        return jdbcUrl.startsWith("jdbc:duckdb:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
