package org.dbear.plugin.api.nosql.turso;

import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.List;
import java.util.Map;

public interface TursoProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.DISTRIBUTED_SQL;
    }
    
    List<TursoDatabaseInfo> listDatabases(NoSqlConnection conn) throws NoSqlException;
    
    TursoDatabaseInfo getDatabaseInfo(NoSqlConnection conn, String database) throws NoSqlException;
    
    TursoDatabaseInfo createDatabase(NoSqlConnection conn, String name, String group, 
                                     String region) throws NoSqlException;
    
    void deleteDatabase(NoSqlConnection conn, String database) throws NoSqlException;
    
    List<TursoGroupInfo> listGroups(NoSqlConnection conn) throws NoSqlException;
    
    TursoGroupInfo createGroup(NoSqlConnection conn, String name, String primaryRegion,
                               List<String> replicaRegions) throws NoSqlException;
    
    void deleteGroup(NoSqlConnection conn, String group) throws NoSqlException;
    
    List<TursoLocationInfo> listLocations(NoSqlConnection conn) throws NoSqlException;
    
    List<TursoReplicaInfo> listReplicas(NoSqlConnection conn, String database) throws NoSqlException;
    
    TursoReplicaInfo addReplica(NoSqlConnection conn, String database, 
                                String region) throws NoSqlException;
    
    void removeReplica(NoSqlConnection conn, String database, String region) throws NoSqlException;
    
    TursoBranchInfo createBranch(NoSqlConnection conn, String database, 
                                 String branchName) throws NoSqlException;
    
    List<TursoBranchInfo> listBranches(NoSqlConnection conn, String database) throws NoSqlException;
    
    void deleteBranch(NoSqlConnection conn, String database, String branchName) throws NoSqlException;
    
    TursoTokenInfo createToken(NoSqlConnection conn, String database, 
                               String expiration, String authorization) throws NoSqlException;
    
    void revokeTokens(NoSqlConnection conn, String database) throws NoSqlException;
    
    TursoUsageInfo getUsage(NoSqlConnection conn) throws NoSqlException;
    
    TursoUsageInfo getDatabaseUsage(NoSqlConnection conn, String database) throws NoSqlException;
}
