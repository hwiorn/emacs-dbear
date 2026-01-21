package org.dbear.plugin.db2i;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class DB2iDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.ibm.as400.access.AS400JDBCDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        return String.format("jdbc:as400://%s/%s", host, database != null ? database : "*LOCAL");
    }

    @Override
    public int getDefaultPort() {
        return 446;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("naming", "sql");
        props.setProperty("date format", "iso");
        props.setProperty("time format", "iso");
        props.setProperty("transaction isolation", "read committed");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:as400:");
    }
}
