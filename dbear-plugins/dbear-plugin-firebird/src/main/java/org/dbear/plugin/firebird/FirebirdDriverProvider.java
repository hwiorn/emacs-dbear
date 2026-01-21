package org.dbear.plugin.firebird;

import org.dbear.plugin.api.DriverProvider;
import java.sql.Driver;
import java.util.Properties;

public class FirebirdDriverProvider implements DriverProvider {
    @Override public String getDriverClassName() { return "org.firebirdsql.jdbc.FBDriver"; }
    @Override public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:firebirdsql://%s:%d/%s", host, actualPort, database);
    }
    @Override public int getDefaultPort() { return 3050; }
    @Override public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("encoding", "UTF8");
        return props;
    }
    @Override public Driver loadDriver() throws Exception {
        return (Driver) Class.forName(getDriverClassName()).getDeclaredConstructor().newInstance();
    }
    @Override public boolean acceptsUrl(String url) { return url != null && url.startsWith("jdbc:firebirdsql:"); }
}
