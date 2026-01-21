package org.dbear.plugin.iotdb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class IoTDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "iotdb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.apache.iotdb.jdbc.IoTDBDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.apache.iotdb:iotdb-jdbc:1.3.0"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:iotdb://localhost:6667/";
    }
    
    @Override
    public int getDefaultPort() {
        return 6667;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("user", "root");
        props.setProperty("password", "root");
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
        return jdbcUrl.toLowerCase().startsWith("jdbc:iotdb:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
