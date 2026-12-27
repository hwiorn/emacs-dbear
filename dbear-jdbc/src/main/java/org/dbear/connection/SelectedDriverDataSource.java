package org.dbear.connection;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

/** Binds every physical connection to the registry's driver, even when JDBC URL schemes overlap. */
public final class SelectedDriverDataSource implements DataSource {
    private final Driver driver;
    private final String url;
    private final Properties properties = new Properties();

    SelectedDriverDataSource(Driver driver, String url, Properties properties, String user, String password) {
        this.driver = driver;
        this.url = url;
        this.properties.putAll(properties);
        if (user != null) this.properties.setProperty("user", user);
        if (password != null) this.properties.setProperty("password", password);
    }

    public static Connection open(Driver driver, String url, Properties properties) throws SQLException {
        Connection connection = driver.connect(url, properties);
        if (connection == null) {
            throw new SQLException("Selected JDBC driver does not accept the connection URL", "08001");
        }
        return connection;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return getConnection(null, null);
    }

    @Override
    public Connection getConnection(String user, String password) throws SQLException {
        Properties copy = (Properties) properties.clone();
        if (user != null) copy.setProperty("user", user);
        if (password != null) copy.setProperty("password", password);
        return open(driver, url, copy);
    }

    @Override
    public PrintWriter getLogWriter() {
        return null;
    }

    @Override
    public void setLogWriter(PrintWriter writer) throws SQLException {
        throw new SQLFeatureNotSupportedException("JDBC drivers do not expose a per-source log writer");
    }

    @Override
    public int getLoginTimeout() {
        return 0;
    }

    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        // DriverManager.setLoginTimeout would change unrelated drivers in the same JVM.
        throw new SQLFeatureNotSupportedException("Use driver properties to configure a login timeout");
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        return driver.getParentLogger();
    }

    @Override
    public boolean isWrapperFor(Class<?> type) {
        return type.isInstance(this);
    }

    @Override
    public <T> T unwrap(Class<T> type) throws SQLException {
        if (isWrapperFor(type)) return type.cast(this);
        throw new SQLException("Not a wrapper for " + type.getName());
    }
}
