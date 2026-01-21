package org.dbear.plugin.dameng;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class DamengDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "dameng";
    }
    
    @Override
    public String getDriverClassName() {
        return "dm.jdbc.driver.DmDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.dameng:DmJdbcDriver18:8.1.2.192"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:dm://localhost:5236";
    }
    
    @Override
    public int getDefaultPort() {
        return 5236;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("encoding", "UTF-8");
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
        return jdbcUrl.toLowerCase().startsWith("jdbc:dm:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}
