package org.dbear.plugin.spanner;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class SpannerDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.google.cloud.spanner.jdbc.JdbcDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        return String.format("jdbc:cloudspanner:/projects/%s/instances/%s/databases/%s",
            host != null ? host : "project-id",
            database != null ? database : "instance-id",
            "database-id");
    }

    @Override
    public int getDefaultPort() {
        return 443;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("autocommit", "false");
        props.setProperty("readonly", "false");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:cloudspanner:");
    }
}
