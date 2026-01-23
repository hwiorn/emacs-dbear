package org.dbear.plugin.api.nosql;

public class NoSqlException extends Exception {
    
    private final String errorCode;
    
    public NoSqlException(String message) {
        super(message);
        this.errorCode = "NOSQL_ERROR";
    }
    
    public NoSqlException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
    
    public NoSqlException(String message, Throwable cause) {
        super(message, cause);
        this.errorCode = "NOSQL_ERROR";
    }
    
    public NoSqlException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }
    
    public String getErrorCode() {
        return errorCode;
    }
}
