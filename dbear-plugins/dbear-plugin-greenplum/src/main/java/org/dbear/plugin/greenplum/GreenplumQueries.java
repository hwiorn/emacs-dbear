package org.dbear.plugin.greenplum;

public class GreenplumQueries {
    
    public static final String GET_DISTRIBUTION_POLICY = 
        "SELECT attrnums FROM gp_distribution_policy WHERE localoid = ?::regclass";
    
    public static final String GET_SEGMENTS = 
        "SELECT dbid, content, role, preferred_role, mode, status, port, hostname, address " +
        "FROM gp_segment_configuration ORDER BY content, role";
    
    public static final String GET_TABLE_SIZE = 
        "SELECT pg_size_pretty(pg_total_relation_size(?::regclass)) AS total_size, " +
        "       pg_size_pretty(pg_relation_size(?::regclass)) AS table_size";
    
    public static final String GET_EXTERNAL_TABLES = 
        "SELECT relname, location, fmttype, fmtopts, command, rejectlimit, rejectlimittype " +
        "FROM pg_exttable e JOIN pg_class c ON e.reloid = c.oid " +
        "JOIN pg_namespace n ON c.relnamespace = n.oid " +
        "WHERE n.nspname = ? ORDER BY relname";
    
    public static final String GET_PARTITION_INFO = 
        "SELECT partitiontablename, partitionname, partitiontype, " +
        "       partitionrangestart, partitionrangeend, partitionlistvalues " +
        "FROM pg_partitions WHERE schemaname = ? AND tablename = ? " +
        "ORDER BY partitionposition";
    
    public static final String GET_RESOURCE_QUEUES = 
        "SELECT rsqname, rsqcountlimit, rsqcostlimit, rsqovercommit, rsqignorecostlimit " +
        "FROM pg_resqueue ORDER BY rsqname";
    
    public static final String GET_VERSION = 
        "SELECT version()";
}
