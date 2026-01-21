package org.dbear.plugin.gbase8s;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class GBase8sDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.gbasedbt.jdbc.Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:gbasedbt-sqli://%s:%d/%s:GBASEDBTSERVER=gbase01", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 9088;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("NEWCODESET", "UTF-8,utf8,57372");
        props.setProperty("IFX_LOCK_MODE_WAIT", "10");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && (url.startsWith("jdbc:gbasedbt-sqli:") || url.startsWith("jdbc:gbasedbt:"));
    }
}
