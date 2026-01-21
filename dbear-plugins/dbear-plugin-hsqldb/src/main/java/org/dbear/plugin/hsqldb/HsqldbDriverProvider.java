package org.dbear.plugin.hsqldb;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class HsqldbDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "org.hsqldb.jdbc.JDBCDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        if (host == null || host.isEmpty() || "localhost".equals(host)) {
            return String.format("jdbc:hsqldb:file:%s", database != null ? database : "testdb");
        }
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:hsqldb:hsql://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 9001;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("shutdown", "true");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:hsqldb:");
    }
}
