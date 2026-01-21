package org.dbear.plugin.redshift;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class RedshiftDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "redshift";
    }
    
    @Override
    public String getDriverClassName() {
        return "com.amazon.redshift.jdbc.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.amazon.redshift:redshift-jdbc42:2.1.0.26"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:redshift://<cluster-endpoint>:5439/<database>";
    }
    
    @Override
    public int getDefaultPort() {
        return 5439;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("ssl", "true");
        props.setProperty("sslfactory", "com.amazon.redshift.ssl.NonValidatingFactory");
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
        return jdbcUrl.startsWith("jdbc:redshift:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        if (jdbcUrl == null) return null;
        
        if (!jdbcUrl.contains("ssl=")) {
            if (jdbcUrl.contains("?")) {
                jdbcUrl += "&ssl=true";
            } else {
                jdbcUrl += "?ssl=true";
            }
        }
        
        return jdbcUrl;
    }
}
