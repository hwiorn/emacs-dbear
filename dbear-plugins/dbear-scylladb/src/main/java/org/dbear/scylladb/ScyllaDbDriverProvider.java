package org.dbear.scylladb;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.scylladb.*;
import org.pf4j.Extension;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.util.*;
import java.util.stream.Collectors;

@Extension
public class ScyllaDbDriverProvider implements ScyllaDbProvider {
    
    @Override
    public String getDriverId() {
        return "scylladb";
    }
    
    @Override
    public String getDriverName() {
        return "ScyllaDB (Alternator)";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("software.amazon.awssdk", "dynamodb", "2.25.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 8000;
    }
    
    @Override
    public String getUrlTemplate() {
        return "http://{host}:{port}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password,
                                   Map<String, String> properties) throws NoSqlException {
        String accessKey = properties.getOrDefault("accessKey", user);
        String secretKey = properties.getOrDefault("secretKey", password);
        
        ScyllaDbConnection conn = new ScyllaDbConnection(url, accessKey, secretKey);
        conn.ping();
        return conn;
    }
    
    private DynamoDbClient getClient(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof ScyllaDbConnection)) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected ScyllaDbConnection");
        }
        return ((ScyllaDbConnection) conn).getClient();
    }
    
    @Override
    public List<String> listTables(NoSqlConnection conn) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            ListTablesResponse response = client.listTables();
            return response.tableNames();
        } catch (Exception e) {
            throw new NoSqlException("LIST_TABLES_FAILED", e.getMessage());
        }
    }
    
    @Override
    public ScyllaTableInfo describeTable(NoSqlConnection conn, String tableName) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            DescribeTableResponse response = client.describeTable(
                DescribeTableRequest.builder().tableName(tableName).build()
            );
            
            TableDescription table = response.table();
            
            List<ScyllaAttributeDefinition> attrs = table.attributeDefinitions().stream()
                .map(a -> new ScyllaAttributeDefinition(a.attributeName(), a.attributeTypeAsString()))
                .collect(Collectors.toList());
            
            List<ScyllaKeySchemaElement> keys = table.keySchema().stream()
                .map(k -> new ScyllaKeySchemaElement(k.attributeName(), k.keyTypeAsString()))
                .collect(Collectors.toList());
            
            return new ScyllaTableInfo(
                table.tableName(),
                table.tableStatusAsString(),
                attrs,
                keys,
                table.itemCount(),
                table.tableSizeBytes(),
                table.creationDateTime() != null ? table.creationDateTime().toString() : null
            );
        } catch (Exception e) {
            throw new NoSqlException("DESCRIBE_TABLE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createTable(NoSqlConnection conn, String tableName,
                           List<ScyllaAttributeDefinition> attributes,
                           List<ScyllaKeySchemaElement> keySchema,
                           Map<String, Object> options) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            List<AttributeDefinition> attrDefs = attributes.stream()
                .map(a -> AttributeDefinition.builder()
                    .attributeName(a.attributeName())
                    .attributeType(ScalarAttributeType.fromValue(a.attributeType()))
                    .build())
                .collect(Collectors.toList());
            
            List<KeySchemaElement> keys = keySchema.stream()
                .map(k -> KeySchemaElement.builder()
                    .attributeName(k.attributeName())
                    .keyType(KeyType.fromValue(k.keyType()))
                    .build())
                .collect(Collectors.toList());
            
            CreateTableRequest.Builder builder = CreateTableRequest.builder()
                .tableName(tableName)
                .attributeDefinitions(attrDefs)
                .keySchema(keys)
                .billingMode(BillingMode.PAY_PER_REQUEST);
            
            client.createTable(builder.build());
        } catch (Exception e) {
            throw new NoSqlException("CREATE_TABLE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deleteTable(NoSqlConnection conn, String tableName) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            client.deleteTable(DeleteTableRequest.builder().tableName(tableName).build());
        } catch (Exception e) {
            throw new NoSqlException("DELETE_TABLE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getItem(NoSqlConnection conn, String tableName,
                                       Map<String, Object> key) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, AttributeValue> keyMap = convertToAttributeValues(key);
            
            GetItemResponse response = client.getItem(
                GetItemRequest.builder()
                    .tableName(tableName)
                    .key(keyMap)
                    .build()
            );
            
            return convertFromAttributeValues(response.item());
        } catch (Exception e) {
            throw new NoSqlException("GET_ITEM_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void putItem(NoSqlConnection conn, String tableName,
                       Map<String, Object> item) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, AttributeValue> itemMap = convertToAttributeValues(item);
            
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(itemMap)
                    .build()
            );
        } catch (Exception e) {
            throw new NoSqlException("PUT_ITEM_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void updateItem(NoSqlConnection conn, String tableName,
                          Map<String, Object> key,
                          Map<String, Object> updates) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, AttributeValue> keyMap = convertToAttributeValues(key);
            
            StringBuilder updateExpr = new StringBuilder("SET ");
            Map<String, AttributeValue> exprValues = new HashMap<>();
            Map<String, String> exprNames = new HashMap<>();
            
            int i = 0;
            for (Map.Entry<String, Object> entry : updates.entrySet()) {
                if (i > 0) updateExpr.append(", ");
                String nameKey = "#n" + i;
                String valueKey = ":v" + i;
                updateExpr.append(nameKey).append(" = ").append(valueKey);
                exprNames.put(nameKey, entry.getKey());
                exprValues.put(valueKey, toAttributeValue(entry.getValue()));
                i++;
            }
            
            client.updateItem(
                UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(keyMap)
                    .updateExpression(updateExpr.toString())
                    .expressionAttributeNames(exprNames)
                    .expressionAttributeValues(exprValues)
                    .build()
            );
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_ITEM_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deleteItem(NoSqlConnection conn, String tableName,
                          Map<String, Object> key) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, AttributeValue> keyMap = convertToAttributeValues(key);
            
            client.deleteItem(
                DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(keyMap)
                    .build()
            );
        } catch (Exception e) {
            throw new NoSqlException("DELETE_ITEM_FAILED", e.getMessage());
        }
    }
    
    @Override
    public ScyllaScanResult scan(NoSqlConnection conn, String tableName,
                                 String filterExpression,
                                 Map<String, Object> expressionValues,
                                 int limit, String startKey) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            ScanRequest.Builder builder = ScanRequest.builder()
                .tableName(tableName);
            
            if (filterExpression != null && !filterExpression.isEmpty()) {
                builder.filterExpression(filterExpression);
            }
            
            if (expressionValues != null && !expressionValues.isEmpty()) {
                builder.expressionAttributeValues(convertToAttributeValues(expressionValues));
            }
            
            if (limit > 0) {
                builder.limit(limit);
            }
            
            ScanResponse response = client.scan(builder.build());
            
            List<Map<String, Object>> items = response.items().stream()
                .map(this::convertFromAttributeValues)
                .collect(Collectors.toList());
            
            String lastKey = null;
            if (response.lastEvaluatedKey() != null && !response.lastEvaluatedKey().isEmpty()) {
                lastKey = response.lastEvaluatedKey().toString();
            }
            
            return new ScyllaScanResult(items, response.count(), response.scannedCount(), lastKey);
        } catch (Exception e) {
            throw new NoSqlException("SCAN_FAILED", e.getMessage());
        }
    }
    
    @Override
    public ScyllaQueryResult query(NoSqlConnection conn, String tableName,
                                   String keyConditionExpression,
                                   String filterExpression,
                                   Map<String, Object> expressionValues,
                                   int limit, String startKey) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            QueryRequest.Builder builder = QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression(keyConditionExpression);
            
            if (filterExpression != null && !filterExpression.isEmpty()) {
                builder.filterExpression(filterExpression);
            }
            
            if (expressionValues != null && !expressionValues.isEmpty()) {
                builder.expressionAttributeValues(convertToAttributeValues(expressionValues));
            }
            
            if (limit > 0) {
                builder.limit(limit);
            }
            
            QueryResponse response = client.query(builder.build());
            
            List<Map<String, Object>> items = response.items().stream()
                .map(this::convertFromAttributeValues)
                .collect(Collectors.toList());
            
            String lastKey = null;
            if (response.lastEvaluatedKey() != null && !response.lastEvaluatedKey().isEmpty()) {
                lastKey = response.lastEvaluatedKey().toString();
            }
            
            return new ScyllaQueryResult(items, response.count(), response.scannedCount(), lastKey);
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void batchWriteItems(NoSqlConnection conn,
                               Map<String, List<ScyllaBatchWriteRequest>> requestItems) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, List<WriteRequest>> writeRequests = new HashMap<>();
            
            for (Map.Entry<String, List<ScyllaBatchWriteRequest>> entry : requestItems.entrySet()) {
                List<WriteRequest> requests = entry.getValue().stream()
                    .map(req -> {
                        if ("PUT".equals(req.operation())) {
                            return WriteRequest.builder()
                                .putRequest(PutRequest.builder()
                                    .item(convertToAttributeValues(req.item()))
                                    .build())
                                .build();
                        } else {
                            return WriteRequest.builder()
                                .deleteRequest(DeleteRequest.builder()
                                    .key(convertToAttributeValues(req.key()))
                                    .build())
                                .build();
                        }
                    })
                    .collect(Collectors.toList());
                writeRequests.put(entry.getKey(), requests);
            }
            
            client.batchWriteItem(
                BatchWriteItemRequest.builder()
                    .requestItems(writeRequests)
                    .build()
            );
        } catch (Exception e) {
            throw new NoSqlException("BATCH_WRITE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, List<Map<String, Object>>> batchGetItems(NoSqlConnection conn,
                               Map<String, ScyllaBatchGetRequest> requestItems) throws NoSqlException {
        try {
            DynamoDbClient client = getClient(conn);
            
            Map<String, KeysAndAttributes> keysAndAttrs = new HashMap<>();
            
            for (Map.Entry<String, ScyllaBatchGetRequest> entry : requestItems.entrySet()) {
                List<Map<String, AttributeValue>> keys = entry.getValue().keys().stream()
                    .map(this::convertToAttributeValues)
                    .collect(Collectors.toList());
                
                KeysAndAttributes.Builder builder = KeysAndAttributes.builder().keys(keys);
                
                if (entry.getValue().projectionExpression() != null) {
                    builder.projectionExpression(String.join(", ", entry.getValue().projectionExpression()));
                }
                
                keysAndAttrs.put(entry.getKey(), builder.build());
            }
            
            BatchGetItemResponse response = client.batchGetItem(
                BatchGetItemRequest.builder()
                    .requestItems(keysAndAttrs)
                    .build()
            );
            
            Map<String, List<Map<String, Object>>> result = new HashMap<>();
            for (Map.Entry<String, List<Map<String, AttributeValue>>> entry : response.responses().entrySet()) {
                List<Map<String, Object>> items = entry.getValue().stream()
                    .map(this::convertFromAttributeValues)
                    .collect(Collectors.toList());
                result.put(entry.getKey(), items);
            }
            
            return result;
        } catch (Exception e) {
            throw new NoSqlException("BATCH_GET_FAILED", e.getMessage());
        }
    }
    
    private Map<String, AttributeValue> convertToAttributeValues(Map<String, Object> map) {
        if (map == null) return new HashMap<>();
        
        Map<String, AttributeValue> result = new HashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            result.put(entry.getKey(), toAttributeValue(entry.getValue()));
        }
        return result;
    }
    
    private AttributeValue toAttributeValue(Object value) {
        if (value == null) {
            return AttributeValue.builder().nul(true).build();
        } else if (value instanceof String) {
            return AttributeValue.builder().s((String) value).build();
        } else if (value instanceof Number) {
            return AttributeValue.builder().n(value.toString()).build();
        } else if (value instanceof Boolean) {
            return AttributeValue.builder().bool((Boolean) value).build();
        } else if (value instanceof List) {
            List<AttributeValue> list = ((List<?>) value).stream()
                .map(this::toAttributeValue)
                .collect(Collectors.toList());
            return AttributeValue.builder().l(list).build();
        } else if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            return AttributeValue.builder().m(convertToAttributeValues(map)).build();
        } else {
            return AttributeValue.builder().s(value.toString()).build();
        }
    }
    
    private Map<String, Object> convertFromAttributeValues(Map<String, AttributeValue> map) {
        if (map == null) return new HashMap<>();
        
        Map<String, Object> result = new HashMap<>();
        for (Map.Entry<String, AttributeValue> entry : map.entrySet()) {
            result.put(entry.getKey(), fromAttributeValue(entry.getValue()));
        }
        return result;
    }
    
    private Object fromAttributeValue(AttributeValue value) {
        if (value.s() != null) {
            return value.s();
        } else if (value.n() != null) {
            String n = value.n();
            if (n.contains(".")) {
                return Double.parseDouble(n);
            } else {
                return Long.parseLong(n);
            }
        } else if (value.bool() != null) {
            return value.bool();
        } else if (value.hasL()) {
            return value.l().stream()
                .map(this::fromAttributeValue)
                .collect(Collectors.toList());
        } else if (value.hasM()) {
            return convertFromAttributeValues(value.m());
        } else if (value.nul() != null && value.nul()) {
            return null;
        } else {
            return value.toString();
        }
    }
}
