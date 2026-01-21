package org.dbear.plugin.db2zos;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class DB2zosDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.ibm.db2.jcc.DB2Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:db2://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 446;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("currentSchema", "");
        props.setProperty("retrieveMessagesFromServerOnGetMessage", "true");
        props.setProperty("emulateParameterMetaDataForZCalls", "1");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:db2:") && url.contains("//");
    }
}
