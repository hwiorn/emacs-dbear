package org.dbear.plugin.api.nosql;

import java.io.Closeable;

public interface NoSqlConnection extends Closeable {
    
    String getConnectionId();
    
    String getDriverId();
    
    boolean isConnected();
    
    void ping() throws NoSqlException;
    
    @Override
    void close();
}
