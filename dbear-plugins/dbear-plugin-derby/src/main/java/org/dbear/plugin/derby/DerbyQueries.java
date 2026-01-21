package org.dbear.plugin.derby;

public class DerbyQueries {
    
    public static final String GET_SCHEMAS = 
        "SELECT SCHEMANAME, AUTHORIZATIONID " +
        "FROM SYS.SYSSCHEMAS " +
        "ORDER BY SCHEMANAME";
    
    public static final String GET_TABLES = 
        "SELECT t.TABLENAME, t.TABLETYPE, s.SCHEMANAME " +
        "FROM SYS.SYSTABLES t " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? " +
        "ORDER BY t.TABLENAME";
    
    public static final String GET_COLUMNS = 
        "SELECT c.COLUMNNAME, c.COLUMNNUMBER, c.COLUMNDATATYPE, " +
        "       c.COLUMNDEFAULT, c.AUTOINCREMENTVALUE, c.AUTOINCREMENTSTART, " +
        "       c.AUTOINCREMENTINC " +
        "FROM SYS.SYSCOLUMNS c " +
        "JOIN SYS.SYSTABLES t ON c.REFERENCEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY c.COLUMNNUMBER";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT con.CONSTRAINTNAME, col.COLUMNNAME, col.COLUMNNUMBER " +
        "FROM SYS.SYSCONSTRAINTS con " +
        "JOIN SYS.SYSKEYS k ON con.CONSTRAINTID = k.CONSTRAINTID " +
        "JOIN SYS.SYSCONGLOMERATES cg ON k.CONGLOMERATEID = cg.CONGLOMERATEID " +
        "JOIN SYS.SYSTABLES t ON con.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "JOIN SYS.SYSCOLUMNS col ON t.TABLEID = col.REFERENCEID " +
        "WHERE con.TYPE = 'P' AND s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY col.COLUMNNUMBER";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT con.CONSTRAINTNAME, fk.DELETERULE, fk.UPDATERULE, " +
        "       refcon.CONSTRAINTNAME AS REFCONSTRAINTNAME, " +
        "       reft.TABLENAME AS REFTABLENAME " +
        "FROM SYS.SYSCONSTRAINTS con " +
        "JOIN SYS.SYSFOREIGNKEYS fk ON con.CONSTRAINTID = fk.CONSTRAINTID " +
        "JOIN SYS.SYSCONSTRAINTS refcon ON fk.KEYCONSTRAINTID = refcon.CONSTRAINTID " +
        "JOIN SYS.SYSTABLES reft ON refcon.TABLEID = reft.TABLEID " +
        "JOIN SYS.SYSTABLES t ON con.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE con.TYPE = 'F' AND s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY con.CONSTRAINTNAME";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT con.CONSTRAINTNAME " +
        "FROM SYS.SYSCONSTRAINTS con " +
        "JOIN SYS.SYSTABLES t ON con.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE con.TYPE = 'U' AND s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY con.CONSTRAINTNAME";
    
    public static final String GET_CHECK_CONSTRAINTS = 
        "SELECT con.CONSTRAINTNAME, ck.CHECKDEFINITION " +
        "FROM SYS.SYSCONSTRAINTS con " +
        "JOIN SYS.SYSCHECKS ck ON con.CONSTRAINTID = ck.CONSTRAINTID " +
        "JOIN SYS.SYSTABLES t ON con.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE con.TYPE = 'C' AND s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY con.CONSTRAINTNAME";
    
    public static final String GET_INDEXES = 
        "SELECT cg.CONGLOMERATENAME, cg.ISINDEX, cg.ISCONSTRAINT, " +
        "       cg.DESCRIPTOR " +
        "FROM SYS.SYSCONGLOMERATES cg " +
        "JOIN SYS.SYSTABLES t ON cg.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE cg.ISINDEX = true AND s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY cg.CONGLOMERATENAME";
    
    public static final String GET_VIEWS = 
        "SELECT t.TABLENAME, v.VIEWDEFINITION, v.CHECKOPTION " +
        "FROM SYS.SYSTABLES t " +
        "JOIN SYS.SYSVIEWS v ON t.TABLEID = v.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? " +
        "ORDER BY t.TABLENAME";
    
    public static final String GET_PROCEDURES = 
        "SELECT a.ALIAS, a.ALIASTYPE, a.JAVACLASSNAME, a.ALIASINFO, " +
        "       a.SPECIFICNAME " +
        "FROM SYS.SYSALIASES a " +
        "JOIN SYS.SYSSCHEMAS s ON a.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? AND a.ALIASTYPE IN ('P', 'F') " +
        "ORDER BY a.ALIAS";
    
    public static final String GET_TRIGGERS = 
        "SELECT tr.TRIGGERNAME, tr.EVENT, tr.FIRINGTIME, " +
        "       tr.TYPE, tr.TRIGGERDEFINITION, t.TABLENAME " +
        "FROM SYS.SYSTRIGGERS tr " +
        "JOIN SYS.SYSTABLES t ON tr.TABLEID = t.TABLEID " +
        "JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? AND t.TABLENAME = ? " +
        "ORDER BY tr.TRIGGERNAME";
    
    public static final String GET_SEQUENCES = 
        "SELECT SEQUENCENAME, STARTVALUE, MINIMUMVALUE, MAXIMUMVALUE, " +
        "       INCREMENT, CYCLEOPTION, CURRENTVALUE " +
        "FROM SYS.SYSSEQUENCES seq " +
        "JOIN SYS.SYSSCHEMAS s ON seq.SCHEMAID = s.SCHEMAID " +
        "WHERE s.SCHEMANAME = ? " +
        "ORDER BY SEQUENCENAME";
    
    public static final String GET_VERSION = 
        "VALUES SYSCS_UTIL.SYSCS_GET_DATABASE_PROPERTY('DataDictionaryVersion')";
}
