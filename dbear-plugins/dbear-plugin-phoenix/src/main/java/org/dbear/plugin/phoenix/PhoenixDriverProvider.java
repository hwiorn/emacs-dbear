package org.dbear.plugin.phoenix;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class PhoenixDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "org.apache.phoenix.jdbc.PhoenixDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        if (database != null && !database.isEmpty()) {
            return String.format("jdbc:phoenix:%s:%d:/%s", host, actualPort, database);
        }
        return String.format("jdbc:phoenix:%s:%d", host, actualPort);
    }

    @Override
    public int getDefaultPort() {
        return 2181;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("phoenix.schema.isNamespaceMappingEnabled", "true");
        props.setProperty("phoenix.schema.mapSystemTablesToNamespace", "true");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:phoenix:");
    }
}
