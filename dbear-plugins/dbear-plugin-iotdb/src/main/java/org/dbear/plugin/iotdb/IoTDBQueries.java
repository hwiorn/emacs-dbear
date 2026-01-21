package org.dbear.plugin.iotdb;

public class IoTDBQueries {
    
    public static final String GET_STORAGE_GROUPS = 
        "SHOW STORAGE GROUP";
    
    public static final String GET_DATABASES = 
        "SHOW DATABASES";
    
    public static final String GET_DEVICES = 
        "SHOW DEVICES %s";
    
    public static final String GET_TIMESERIES = 
        "SHOW TIMESERIES %s";
    
    public static final String GET_TIMESERIES_IN_DEVICE = 
        "SHOW TIMESERIES %s.*";
    
    public static final String GET_CHILD_PATHS = 
        "SHOW CHILD PATHS %s";
    
    public static final String GET_CHILD_NODES = 
        "SHOW CHILD NODES %s";
    
    public static final String GET_SCHEMA_TEMPLATES = 
        "SHOW SCHEMA TEMPLATES";
    
    public static final String GET_TEMPLATE_NODES = 
        "SHOW NODES IN SCHEMA TEMPLATE %s";
    
    public static final String GET_PATHS_USING_TEMPLATE = 
        "SHOW PATHS USING SCHEMA TEMPLATE %s";
    
    public static final String GET_FUNCTIONS = 
        "SHOW FUNCTIONS";
    
    public static final String GET_TRIGGERS = 
        "SHOW TRIGGERS";
    
    public static final String GET_CONTINUOUS_QUERIES = 
        "SHOW CONTINUOUS QUERIES";
    
    public static final String GET_PIPES = 
        "SHOW PIPES";
    
    public static final String GET_PIPE_PLUGINS = 
        "SHOW PIPEPLUGINS";
    
    public static final String GET_CLUSTER_INFO = 
        "SHOW CLUSTER";
    
    public static final String GET_CLUSTER_DETAILS = 
        "SHOW CLUSTER DETAILS";
    
    public static final String GET_REGIONS = 
        "SHOW REGIONS";
    
    public static final String GET_DATA_REGIONS = 
        "SHOW DATA REGIONS";
    
    public static final String GET_SCHEMA_REGIONS = 
        "SHOW SCHEMA REGIONS";
    
    public static final String GET_CONFIG_NODES = 
        "SHOW CONFIGNODES";
    
    public static final String GET_DATA_NODES = 
        "SHOW DATANODES";
    
    public static final String GET_USERS = 
        "LIST USER";
    
    public static final String GET_ROLES = 
        "LIST ROLE";
    
    public static final String GET_USER_PRIVILEGES = 
        "LIST PRIVILEGES USER %s";
    
    public static final String GET_ROLE_PRIVILEGES = 
        "LIST PRIVILEGES ROLE %s";
    
    public static final String GET_TTL = 
        "SHOW ALL TTL";
    
    public static final String GET_FLUSH_INFO = 
        "SHOW FLUSH INFO";
    
    public static final String GET_QUERY_PROCESSLIST = 
        "SHOW QUERY PROCESSLIST";
    
    public static final String GET_LOCK_INFO = 
        "SHOW LOCK INFO %s";
    
    public static final String COUNT_TIMESERIES = 
        "COUNT TIMESERIES %s";
    
    public static final String COUNT_DEVICES = 
        "COUNT DEVICES %s";
    
    public static final String COUNT_NODES = 
        "COUNT NODES %s LEVEL=%d";
    
    public static final String GET_VERSION = 
        "SHOW VERSION";
    
    public static final String CHECK_IOTDB = 
        "SHOW VERSION";
}
