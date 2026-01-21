package org.dbear.plugin.bigquery;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class BigQueryDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "bigquery";
    }
    
    @Override
    public String getDriverClassName() {
        return "com.simba.googlebigquery.jdbc.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.google.cloud:google-cloud-bigquery:2.38.2"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId=<project_id>;OAuthType=0;";
    }
    
    @Override
    public int getDefaultPort() {
        return 443;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("OAuthType", "0");
        props.setProperty("Timeout", "10000");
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
        return jdbcUrl.startsWith("jdbc:bigquery:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        if (jdbcUrl == null) return null;
        
        if (!jdbcUrl.contains("OAuthType=")) {
            if (jdbcUrl.endsWith(";")) {
                jdbcUrl += "OAuthType=0;";
            } else {
                jdbcUrl += ";OAuthType=0;";
            }
        }
        
        return jdbcUrl;
    }
}
