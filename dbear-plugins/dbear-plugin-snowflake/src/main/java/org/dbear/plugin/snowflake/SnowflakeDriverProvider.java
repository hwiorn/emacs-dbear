package org.dbear.plugin.snowflake;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class SnowflakeDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "snowflake";
    }
    
    @Override
    public String getDriverClassName() {
        return "net.snowflake.client.jdbc.SnowflakeDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:net.snowflake:snowflake-jdbc:3.14.5"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:snowflake://<account>.snowflakecomputing.com/?db=<database>&schema=<schema>";
    }
    
    @Override
    public int getDefaultPort() {
        return 443;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("warehouse", "COMPUTE_WH");
        props.setProperty("role", "PUBLIC");
        props.setProperty("tracing", "OFF");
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
        return jdbcUrl.startsWith("jdbc:snowflake:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        if (jdbcUrl == null) return null;
        
        if (!jdbcUrl.contains("?")) {
            jdbcUrl += "?";
        }
        
        if (!jdbcUrl.contains("warehouse=")) {
            jdbcUrl += "&warehouse=COMPUTE_WH";
        }
        
        return jdbcUrl;
    }
}
