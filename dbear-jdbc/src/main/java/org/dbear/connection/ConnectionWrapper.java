package org.dbear.connection;

import org.dbear.driver.DriverDescriptor;

import java.sql.*;

public class ConnectionWrapper implements AutoCloseable {
    private final String id;
    private final Connection connection;
    private final DriverDescriptor driver;
    private ResultSet currentResultSet;

    public ConnectionWrapper(String id, Connection connection, DriverDescriptor driver) {
        this.id = id;
        this.connection = connection;
        this.driver = driver;
    }

    public String id() {
        return id;
    }

    public Connection connection() {
        return connection;
    }

    public DriverDescriptor driver() {
        return driver;
    }

    public ResultSet currentResultSet() {
        return currentResultSet;
    }

    public void setCurrentResultSet(ResultSet rs) {
        this.currentResultSet = rs;
    }

    @Override
    public void close() throws SQLException {
        if (currentResultSet != null) {
            currentResultSet.close();
        }
        connection.close();
    }
}
