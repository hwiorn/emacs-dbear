package org.dbear.plugin.hive;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class HiveDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "org.apache.hive.jdbc.HiveDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        String db = database != null ? database : "default";
        return String.format("jdbc:hive2://%s:%d/%s", host, actualPort, db);
    }

    @Override
    public int getDefaultPort() {
        return 10000;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("hive.server2.transport.mode", "binary");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:hive2:");
    }
}
