# NoSQL Intelligence - Milestone 8 Planning

> **Status: ✅ Implemented** — Architecture changed from Rust native drivers to Java Bridge approach.
> 16 NoSQL plugins implemented (Document, Key-Value, Graph, Wide-Column, Vector, Distributed SQL).
> See [NOSQL_JAVA_BRIDGE_DESIGN.md](NOSQL_JAVA_BRIDGE_DESIGN.md) for the actual implementation design.

## Overview

This document outlines the original plan for adding NoSQL database support to DBear. Unlike SQL databases that use JDBC, NoSQL databases typically require native protocol implementations.

## Target Databases

### Priority 1: Document Databases
| Database | Protocol | Query Language | Notes |
|----------|----------|----------------|-------|
| MongoDB | MongoDB Wire Protocol | MQL (MongoDB Query Language) | Most popular document DB |
| CouchDB | HTTP REST | Mango Query / MapReduce | Apache project |

### Priority 2: Key-Value / Cache
| Database | Protocol | Query Language | Notes |
|----------|----------|----------------|-------|
| Redis | RESP (Redis Serialization Protocol) | Redis Commands | In-memory, widely used |
| Memcached | Memcached Protocol | Simple commands | Simpler than Redis |

### Priority 3: Graph Databases
| Database | Protocol | Query Language | Notes |
|----------|----------|----------------|-------|
| Neo4j | Bolt Protocol | Cypher | Most popular graph DB |
| Amazon Neptune | HTTP/Bolt | Cypher/Gremlin | AWS managed |
| JanusGraph | Gremlin Server | Gremlin | Open source |

### Priority 4: Wide-Column Stores
| Database | Protocol | Query Language | Notes |
|----------|----------|----------------|-------|
| Cassandra | CQL Binary Protocol | CQL | SQL-like, may work via JDBC |
| HBase | Thrift/REST | HBase Shell | Hadoop ecosystem |
| ScyllaDB | CQL Binary Protocol | CQL | Cassandra-compatible |

## Architecture Considerations

### Current Architecture (SQL)
```
Emacs ↔ Rust Core ↔ Java Bridge (JDBC) ↔ Database
```

### Actual NoSQL Architecture (Implemented)
```
Emacs ↔ Rust Core ↔ Java Bridge (Thrift IPC) ↔ Native Java Drivers ↔ Database
```

> **Note**: The original plan proposed Rust native drivers, but the actual implementation uses
> Java Bridge with native Java drivers (e.g., mongodb-driver-sync, jedis, neo4j-java-driver)
> via the PF4J plugin system, matching the SQL plugin architecture.

### Original Proposal: Native Rust Drivers (Not Used)

1. **Performance**: No JVM overhead for simple operations
2. **Async**: Better integration with tokio runtime
3. **Ecosystem**: Good Rust drivers exist for MongoDB, Redis, etc.
4. **Simplicity**: Direct protocol implementation

### Rust Driver Options (Not Used — Java Drivers Used Instead)

| Database | Crate | Maturity | Notes |
|----------|-------|----------|-------|
| MongoDB | `mongodb` | Stable | Official driver |
| Redis | `redis` | Stable | Well-maintained |
| Neo4j | `neo4rs` | Beta | Community driver |
| Cassandra | `scylla` | Stable | ScyllaDB driver, Cassandra-compatible |

> **Actual Implementation**: Uses Java drivers via PF4J plugins: `mongodb-driver-sync 5.3.1`,
> `jedis 5.2.0`, `neo4j-java-driver 5.27.0`, `java-driver-core 4.18.1`, etc.

## Implementation Plan

### Phase 1: Infrastructure (2-3 weeks)

1. **Abstract Driver Interface**
   - Create `NoSqlDriver` trait in Rust
   - Define common operations: connect, query, browse, metadata
   - Support for different result formats (documents, key-value, graphs)

2. **Result Display Adaptation**
   - Extend `dbear-result.el` for non-tabular data
   - JSON/document viewer for MongoDB
   - Key-value viewer for Redis
   - Graph visualization for Neo4j (optional)

3. **Query Editor Modes**
   - MongoDB: JSON-based query mode
   - Redis: Command mode
   - Cypher: Graph query mode

### Phase 2: MongoDB Support (2-3 weeks)

1. **Connection**
   - MongoDB connection string support
   - Authentication (SCRAM, X.509)
   - Replica set / sharded cluster support

2. **Browser**
   - List databases
   - List collections
   - Show collection stats

3. **Query**
   - Find documents (MQL)
   - Aggregation pipeline
   - Insert/Update/Delete

4. **Intelligence**
   - Collection schema inference
   - Field autocompletion
   - Query validation

### Phase 3: Redis Support (1-2 weeks)

1. **Connection**
   - Redis connection (standalone, cluster, sentinel)
   - Authentication

2. **Browser**
   - Key browser with pattern matching
   - Key type detection
   - TTL display

3. **Commands**
   - Command palette
   - Command history
   - Result formatting

### Phase 4: Graph Database Support (2-3 weeks)

1. **Neo4j Connection**
   - Bolt protocol support
   - Authentication

2. **Browser**
   - Node labels
   - Relationship types
   - Property keys

3. **Cypher Query**
   - Cypher syntax highlighting
   - Query execution
   - Result visualization (table + optional graph)

## Query Language Support

### MongoDB Query Language (MQL)

```javascript
// Find
db.users.find({ age: { $gt: 21 } })

// Aggregation
db.orders.aggregate([
  { $match: { status: "completed" } },
  { $group: { _id: "$customer", total: { $sum: "$amount" } } }
])
```

**LSP Features Needed:**
- JSON validation
- Operator completion ($gt, $lt, $in, etc.)
- Field name completion (from schema inference)
- Aggregation stage completion

### Redis Commands

```
GET user:1001
HGETALL session:abc123
ZADD leaderboard 100 "player1"
```

**LSP Features Needed:**
- Command completion
- Argument hints
- Key pattern suggestions

### Cypher (Neo4j)

```cypher
MATCH (p:Person)-[:KNOWS]->(friend)
WHERE p.name = 'Alice'
RETURN friend.name, friend.age
```

**LSP Features Needed:**
- Keyword completion
- Label/type completion
- Property completion
- Pattern validation

## UI Considerations

### Document Viewer (MongoDB)
- JSON tree view (collapsible)
- Syntax highlighting
- Edit in place
- Copy path/value

### Key-Value Viewer (Redis)
- Key list with type icons
- Value preview
- TTL indicator
- Bulk operations

### Graph Viewer (Neo4j)
- Table view (default)
- Optional: Simple ASCII graph
- Optional: External graph visualization

## Dependencies

### Rust Crates (Not Used)

> **Note**: These Rust crate dependencies were not used. The actual implementation uses
> Java drivers via the Java Bridge. See `dbear-plugins/` for individual plugin POMs.

```toml
# Original plan (not implemented)
[dependencies]
mongodb = "2.8"
redis = { version = "0.24", features = ["tokio-comp"] }
neo4rs = "0.7"
scylla = "0.12"
```

### Emacs Packages
- `json-mode` - JSON editing
- `graphviz-dot-mode` - Optional graph visualization

## Risks and Mitigations

| Risk | Impact | Mitigation |
|------|--------|------------|
| Driver instability | High | Start with stable drivers (mongodb, redis) |
| Protocol complexity | Medium | Use official/well-tested drivers |
| UI complexity | Medium | Start with table view, add specialized views later |
| Scope creep | High | Focus on core operations first |

## Success Criteria

### MVP (Minimum Viable Product)
- [x] Connect to MongoDB
- [x] Browse collections
- [x] Execute find queries
- [x] Display results as JSON

### Full Release
- [x] MongoDB with aggregation support
- [x] Redis with full command support
- [x] Neo4j with Cypher queries
- [ ] Schema inference for autocompletion

## Timeline Estimate

| Phase | Duration | Deliverable |
|-------|----------|-------------|
| Phase 1: Infrastructure | 2-3 weeks | Driver abstraction, result display |
| Phase 2: MongoDB | 2-3 weeks | Full MongoDB support |
| Phase 3: Redis | 1-2 weeks | Full Redis support |
| Phase 4: Neo4j | 2-3 weeks | Full Neo4j support |
| **Total** | **7-11 weeks** | Complete NoSQL support |

## Next Steps

1. Review and approve this plan
2. Create feature branch `feature/nosql-support`
3. Implement Phase 1 infrastructure
4. Start with MongoDB as the first NoSQL database
