package org.dbear.plugin.databricks;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class DatabricksDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.databricks.client.jdbc.Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        String httpPath = database != null ? database : "sql/protocolv1/o/0/0";
        return String.format("jdbc:databricks://%s:%d/default;transportMode=http;ssl=1;httpPath=%s", 
            host, actualPort, httpPath);
    }

    @Override
    public int getDefaultPort() {
        return 443;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("transportMode", "http");
        props.setProperty("ssl", "1");
        props.setProperty("AuthMech", "3");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && (url.startsWith("jdbc:databricks:") || url.startsWith("jdbc:spark:"));
    }
}
