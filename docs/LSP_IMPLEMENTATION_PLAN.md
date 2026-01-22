# DBear LSP Implementation Plan

## Overview

DBear의 자체 LSP 서버를 Rust로 구현하여 SQL 및 NoSQL 쿼리 언어에 대한 인텔리전스를 제공합니다.

### 핵심 기술 스택

| 컴포넌트 | 기술 | 역할 |
|---------|------|------|
| LSP Framework | `tower-lsp` (Rust) | LSP 프로토콜 구현 |
| SQL Parser | `sqlparser-rs` | SQL 구문 분석, 14+ dialects |
| NoSQL Parser | `tree-sitter` | MongoDB, Cypher 등 구문 분석 |
| Schema Provider | `dbear-jdbc` (Thrift) | 테이블, 컬럼, 함수 메타데이터 |
| AI Integration | OpenAI/Claude API | 자연어 → SQL 변환 (Future) |
| MCP Server | Custom | AI 에이전트용 DBear 도구 제공 (Future) |

---

## Architecture

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                              Emacs                                           │
│  ┌─────────────────────────────────────────────────────────────────────┐    │
│  │  lsp-mode / eglot  ←→  dbear-query-mode                              │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
└─────────────────────────────────┼────────────────────────────────────────────┘
                                  │ LSP Protocol (JSON-RPC over stdio)
                                  ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                         dbear-core (Rust)                                    │
│                                                                              │
│  ┌───────────────────────────────────────────────────────────────────────┐  │
│  │                      tower-lsp Server                                  │  │
│  │                                                                        │  │
│  │  ┌─────────────────────────────────────────────────────────────────┐  │  │
│  │  │                   Language Dispatcher                            │  │  │
│  │  │  connection_id → driver_id → dialect → parser                    │  │  │
│  │  └──────┬──────────────────┬──────────────────┬────────────────────┘  │  │
│  │         │                  │                  │                        │  │
│  │         ▼                  ▼                  ▼                        │  │
│  │  ┌───────────────┐  ┌───────────────┐  ┌───────────────┐              │  │
│  │  │ sqlparser-rs  │  │ tree-sitter   │  │ tree-sitter   │              │  │
│  │  │ (SQL)         │  │ (MongoDB)     │  │ (Cypher)      │              │  │
│  │  │               │  │               │  │               │              │  │
│  │  │ 14 Dialects:  │  │ JSON-based    │  │ Graph query   │              │  │
│  │  │ - PostgreSQL  │  │ query syntax  │  │ language      │              │  │
│  │  │ - MySQL       │  │               │  │               │              │  │
│  │  │ - SQLite      │  │               │  │               │              │  │
│  │  │ - T-SQL       │  │               │  │               │              │  │
│  │  │ - ClickHouse  │  │               │  │               │              │  │
│  │  │ - DuckDB      │  │               │  │               │              │  │
│  │  │ - Oracle      │  │               │  │               │              │  │
│  │  │ - BigQuery    │  │               │  │               │              │  │
│  │  │ - Snowflake   │  │               │  │               │              │  │
│  │  │ - Redshift    │  │               │  │               │              │  │
│  │  │ - Hive        │  │               │  │               │              │  │
│  │  │ - Databricks  │  │               │  │               │              │  │
│  │  │ - Ansi        │  │               │  │               │              │  │
│  │  │ - Generic     │  │               │  │               │              │  │
│  │  └───────┬───────┘  └───────┬───────┘  └───────┬───────┘              │  │
│  │          └──────────────────┴──────────────────┘                       │  │
│  │                             │                                          │  │
│  │  ┌──────────────────────────▼──────────────────────────────────────┐  │  │
│  │  │                    Schema Provider                               │  │  │
│  │  │  - Tables, Columns, Indexes from dbear-jdbc                      │  │  │
│  │  │  - Functions, Procedures                                         │  │  │
│  │  │  - Cached with invalidation                                      │  │  │
│  │  └─────────────────────────────────────────────────────────────────┘  │  │
│  │                             │                                          │  │
│  │  ┌──────────────────────────▼──────────────────────────────────────┐  │  │
│  │  │                    AI Integration (Future)                       │  │  │
│  │  │  - OpenAI / Claude / Local LLM                                   │  │  │
│  │  │  - Schema context → Natural language to SQL                      │  │  │
│  │  │  - Query optimization suggestions                                │  │  │
│  │  └─────────────────────────────────────────────────────────────────┘  │  │
│  └───────────────────────────────────────────────────────────────────────┘  │
│                                  │                                           │
│                                  │ Thrift IPC                                │
│                                  ▼                                           │
│  ┌───────────────────────────────────────────────────────────────────────┐  │
│  │                         dbear-jdbc (Java)                              │  │
│  │  - JDBC Metadata API                                                   │  │
│  │  - 42 plugins, 130+ drivers                                            │  │
│  └───────────────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## Dialect Mapping (전체 130+ 드라이버)

### sqlparser-rs 직접 지원 (14 dialects)

| sqlparser Dialect | DBear Drivers | Notes |
|-------------------|---------------|-------|
| `PostgreSqlDialect` | postgresql, timescaledb, yugabytedb, cockroachdb, greenplum, cloudberry, greengage, materialize, edb, yellowbrick | PG 호환 |
| `MySqlDialect` | mysql, mariadb, tidb, oceanbase, starrocks, ndb-cluster | MySQL 호환 |
| `SQLiteDialect` | sqlite, libsql | |
| `MsSqlDialect` | mssql, sqlserver, azure-sql, babelfish, sybase-jtds, sybase-jconnect, sap-ase | T-SQL 계열 |
| `ClickHouseDialect` | clickhouse, clickhouse-legacy | |
| `DuckDbDialect` | duckdb | |
| `OracleDialect` | oracle | PL/SQL 부분 지원 |
| `BigQueryDialect` | bigquery | Google |
| `SnowflakeDialect` | snowflake | |
| `RedshiftSqlDialect` | redshift | PG 기반 |
| `HiveDialect` | hive, impala | Hadoop |
| `DatabricksDialect` | databricks, spark-sql | Delta Lake |
| `AnsiDialect` | ansi-compliant DBs | 표준 SQL |
| `GenericDialect` | 기타 모든 DB | Fallback |

### Dialect 매핑 코드

```rust
// dbear-core/src/lsp/dialect.rs

use sqlparser::dialect::*;

/// DBear driver ID를 sqlparser Dialect로 매핑
pub fn dialect_for_driver(driver_id: &str) -> Box<dyn Dialect> {
    match driver_id {
        // ===== PostgreSQL 계열 (13 drivers) =====
        "postgresql" | "postgres-jdbc" => Box::new(PostgreSqlDialect {}),
        "timescaledb" | "postgres-timescale-jdbc" => Box::new(PostgreSqlDialect {}),
        "yugabytedb" | "postgres-yugabyte-jdbc" => Box::new(PostgreSqlDialect {}),
        "cockroachdb" | "postgres-cockroach-jdbc" => Box::new(PostgreSqlDialect {}),
        "greenplum" | "postgres-greenplum-jdbc" => Box::new(PostgreSqlDialect {}),
        "cloudberry" => Box::new(PostgreSqlDialect {}),
        "greengage" => Box::new(PostgreSqlDialect {}),
        "materialize" => Box::new(PostgreSqlDialect {}),
        "edb" | "postgres-edb-jdbc" => Box::new(PostgreSqlDialect {}),
        "yellowbrick" => Box::new(PostgreSqlDialect {}),
        "redshift" | "postgres-redshift-jdbc" => Box::new(RedshiftSqlDialect {}),
        
        // ===== MySQL 계열 (5 drivers) =====
        "mysql" | "mysql8" => Box::new(MySqlDialect {}),
        "mariadb" => Box::new(MySqlDialect {}),
        "tidb" => Box::new(MySqlDialect {}),
        "oceanbase" => Box::new(MySqlDialect {}),  // MySQL 모드
        "starrocks" => Box::new(MySqlDialect {}),
        "ndb-cluster" => Box::new(MySqlDialect {}),
        
        // ===== SQLite 계열 (2 drivers) =====
        "sqlite" | "sqlite-jdbc" => Box::new(SQLiteDialect {}),
        "libsql" => Box::new(SQLiteDialect {}),
        
        // ===== SQL Server 계열 (9 drivers) =====
        "mssql" | "sqlserver" => Box::new(MsSqlDialect {}),
        "azure-sql" => Box::new(MsSqlDialect {}),
        "babelfish" => Box::new(MsSqlDialect {}),
        "sybase-jtds" | "sybase-jconnect" => Box::new(MsSqlDialect {}),
        "sap-ase" => Box::new(MsSqlDialect {}),
        
        // ===== Analytics / Cloud =====
        "clickhouse" | "clickhouse-legacy" => Box::new(ClickHouseDialect {}),
        "duckdb" => Box::new(DuckDbDialect {}),
        "oracle" => Box::new(OracleDialect {}),
        "bigquery" => Box::new(BigQueryDialect {}),
        "snowflake" => Box::new(SnowflakeDialect {}),
        
        // ===== Big Data =====
        "hive" => Box::new(HiveDialect {}),
        "impala" => Box::new(HiveDialect {}),
        "databricks" | "spark-sql" => Box::new(DatabricksDialect {}),
        "athena" => Box::new(GenericDialect {}),  // Presto 기반
        "presto" | "trino" => Box::new(GenericDialect {}),
        
        // ===== H2 계열 (3 drivers) =====
        "h2" | "h2-server" | "h2-embedded" => Box::new(GenericDialect {}),
        
        // ===== 기타 RDBMS =====
        "db2" | "db2_i" | "db2_zos" => Box::new(GenericDialect {}),
        "informix" => Box::new(GenericDialect {}),
        "teradata" => Box::new(GenericDialect {}),
        "vertica" => Box::new(GenericDialect {}),
        "exasol" => Box::new(GenericDialect {}),
        "netezza" => Box::new(GenericDialect {}),
        "firebird" => Box::new(GenericDialect {}),
        "derby" => Box::new(GenericDialect {}),
        "hsqldb" => Box::new(GenericDialect {}),
        
        // ===== 지역 특화 RDBMS =====
        "dameng" => Box::new(GenericDialect {}),      // 중국
        "kingbase" => Box::new(GenericDialect {}),    // 중국
        "gbase8s" => Box::new(GenericDialect {}),     // 중국
        "gaussdb" => Box::new(GenericDialect {}),     // Huawei
        "altibase" => Box::new(GenericDialect {}),    // 한국
        "cubrid" => Box::new(GenericDialect {}),      // 한국
        
        // ===== Time Series =====
        "iotdb" => Box::new(GenericDialect {}),
        
        // ===== Fallback =====
        _ => Box::new(GenericDialect {}),
    }
}

/// NoSQL 드라이버인지 확인 (tree-sitter 사용)
pub fn is_nosql_driver(driver_id: &str) -> bool {
    matches!(driver_id, 
        "mongodb" | "elasticsearch" | "opensearch" |
        "neo4j" | "janusgraph" | "neptune" |
        "redis" | "cassandra" | "couchbase"
    )
}

/// NoSQL 쿼리 언어 타입
pub enum NoSqlLanguage {
    MongoDB,        // MongoDB Query Language
    Elasticsearch,  // Elasticsearch Query DSL (JSON)
    Cypher,         // Neo4j Cypher
    Gremlin,        // Apache TinkerPop Gremlin
    Redis,          // Redis Commands
    CQL,            // Cassandra Query Language
}

pub fn nosql_language_for_driver(driver_id: &str) -> Option<NoSqlLanguage> {
    match driver_id {
        "mongodb" => Some(NoSqlLanguage::MongoDB),
        "elasticsearch" | "opensearch" => Some(NoSqlLanguage::Elasticsearch),
        "neo4j" => Some(NoSqlLanguage::Cypher),
        "janusgraph" | "neptune" => Some(NoSqlLanguage::Gremlin),
        "redis" => Some(NoSqlLanguage::Redis),
        "cassandra" => Some(NoSqlLanguage::CQL),
        _ => None,
    }
}
```

---

## LSP Features Implementation

### Phase 1: Core SQL (P0)

| Feature | LSP Method | Implementation |
|---------|------------|----------------|
| **Syntax Diagnostics** | `textDocument/publishDiagnostics` | sqlparser-rs 파싱 에러 |
| **Keyword Completion** | `textDocument/completion` | Dialect별 키워드 목록 |
| **Schema Completion** | `textDocument/completion` | dbear-jdbc 메타데이터 |
| **Formatting** | `textDocument/formatting` | sqlformat crate |

### Phase 2: Enhanced SQL (P1)

| Feature | LSP Method | Implementation |
|---------|------------|----------------|
| **Hover** | `textDocument/hover` | 테이블/컬럼 정보 표시 |
| **Go to Definition** | `textDocument/definition` | 테이블 정의로 이동 |
| **Semantic Tokens** | `textDocument/semanticTokens` | 구문 하이라이팅 |
| **Signature Help** | `textDocument/signatureHelp` | 함수 시그니처 |

### Phase 3: NoSQL (P2)

| Feature | Language | Implementation |
|---------|----------|----------------|
| **MongoDB** | MongoDB Query | tree-sitter-json + 커스텀 검증 |
| **Elasticsearch** | ES Query DSL | tree-sitter-json + DSL 검증 |
| **Cypher** | Neo4j | tree-sitter-cypher |

### Phase 4: AI Integration (P3)

| Feature | Implementation |
|---------|----------------|
| **Natural Language to SQL** | OpenAI/Claude API + Schema Context |
| **Query Optimization** | AI 기반 쿼리 분석 |
| **Error Explanation** | AI 기반 에러 설명 |
| **MCP Server** | AI 에이전트용 DBear 도구 |

---

## Implementation Phases

### Phase 1: Foundation (2-3 weeks)

```
Week 1-2:
├── tower-lsp 기본 구조 설정
├── Document 관리 (didOpen, didChange, didClose)
├── sqlparser-rs 통합
├── Dialect 매핑 구현
└── 기본 Diagnostics (구문 에러)

Week 3:
├── Keyword completion
├── 테스트: PostgreSQL, MySQL, SQLite
└── Emacs lsp-mode/eglot 연동 테스트
```

### Phase 2: Schema Integration (2-3 weeks)

```
Week 4-5:
├── Schema Provider 구현
│   ├── Thrift로 dbear-jdbc에서 메타데이터 조회
│   ├── 캐싱 레이어
│   └── 변경 감지 (invalidation)
├── Schema-aware completion
│   ├── 테이블 이름
│   ├── 컬럼 이름
│   └── 함수 이름
└── Semantic validation
    ├── 테이블 존재 여부
    └── 컬럼 존재 여부

Week 6:
├── Hover (테이블/컬럼 정보)
├── Go to Definition
└── 8개 검증된 DB 테스트
```

### Phase 3: Advanced Features (2-3 weeks)

```
Week 7-8:
├── SQL Formatting (sqlformat)
├── Semantic Tokens (하이라이팅)
├── Signature Help (함수)
└── 추가 dialect 테스트

Week 9:
├── Context-aware completion
│   ├── SELECT 후 → 컬럼
│   ├── FROM 후 → 테이블
│   ├── WHERE 후 → 컬럼 + 연산자
│   └── JOIN 후 → 테이블 + ON 조건
└── Alias 추적
```

### Phase 4: NoSQL Support (3-4 weeks)

```
Week 10-11:
├── tree-sitter 통합
├── MongoDB Query Language
│   ├── JSON 구문 검증
│   ├── 연산자 완성 ($eq, $gt, $in, etc.)
│   └── 컬렉션/필드 완성
└── Elasticsearch Query DSL
    ├── JSON 구문 검증
    └── DSL 키워드 완성

Week 12-13:
├── Cypher (Neo4j)
├── Redis Commands
└── 통합 테스트
```

### Phase 5: AI Integration (4+ weeks)

```
Week 14-15:
├── AI Engine 인터페이스
│   ├── OpenAI
│   ├── Claude
│   └── Local LLM (ollama)
├── Schema Context 생성
│   ├── DDL 생성 (DBeaver의 AISchemaGenerator 참고)
│   └── 토큰 최적화
└── Natural Language to SQL

Week 16-17:
├── MCP Server 구현
│   ├── execute_query tool
│   ├── get_schema tool
│   ├── list_tables tool
│   └── explain_query tool
└── AI 에이전트 연동 테스트
```

---

## File Structure

```
dbear-core/
├── Cargo.toml
└── src/
    ├── main.rs
    ├── lib.rs
    ├── lsp/
    │   ├── mod.rs
    │   ├── server.rs           # tower-lsp 서버
    │   ├── dialect.rs          # Dialect 매핑
    │   ├── document.rs         # Document 관리
    │   ├── completion.rs       # Completion 로직
    │   ├── diagnostics.rs      # Diagnostics 로직
    │   ├── hover.rs            # Hover 정보
    │   ├── formatting.rs       # SQL 포맷팅
    │   └── semantic_tokens.rs  # 시맨틱 토큰
    ├── parser/
    │   ├── mod.rs
    │   ├── sql.rs              # sqlparser-rs 래퍼
    │   └── nosql/
    │       ├── mod.rs
    │       ├── mongodb.rs      # MongoDB 파서
    │       ├── elasticsearch.rs # ES DSL 파서
    │       └── cypher.rs       # Cypher 파서
    ├── schema/
    │   ├── mod.rs
    │   ├── provider.rs         # Schema Provider
    │   ├── cache.rs            # 메타데이터 캐시
    │   └── types.rs            # Table, Column, Function 타입
    ├── ai/
    │   ├── mod.rs
    │   ├── engine.rs           # AI Engine 인터페이스
    │   ├── openai.rs           # OpenAI 구현
    │   ├── claude.rs           # Claude 구현
    │   ├── context.rs          # Schema Context 생성
    │   └── mcp.rs              # MCP Server
    └── ipc/
        ├── mod.rs
        ├── thrift_bridge.rs    # 기존 Thrift IPC
        └── emacs.rs            # Emacs msgpack IPC
```

---

## Dependencies (Cargo.toml)

```toml
[dependencies]
# LSP
tower-lsp = "0.20"
tokio = { version = "1", features = ["full"] }

# SQL Parsing
sqlparser = "0.40"
sqlformat = "0.2"

# NoSQL Parsing (Phase 4)
tree-sitter = "0.20"
tree-sitter-json = "0.20"
# tree-sitter-cypher = "..." (if available)

# Serialization
serde = { version = "1", features = ["derive"] }
serde_json = "1"

# AI (Phase 5)
reqwest = { version = "0.11", features = ["json"] }
async-openai = "0.18"

# Existing
thrift = "0.17"
rmp-serde = "1"
```

---

## Testing Strategy

### Unit Tests

```rust
#[cfg(test)]
mod tests {
    use super::*;
    
    #[test]
    fn test_dialect_mapping() {
        assert!(matches!(
            dialect_for_driver("postgresql").as_any().type_id(),
            std::any::TypeId::of::<PostgreSqlDialect>()
        ));
    }
    
    #[test]
    fn test_sql_parsing() {
        let dialect = dialect_for_driver("postgresql");
        let result = Parser::parse_sql(&*dialect, "SELECT * FROM users");
        assert!(result.is_ok());
    }
    
    #[test]
    fn test_syntax_error_detection() {
        let dialect = dialect_for_driver("postgresql");
        let result = Parser::parse_sql(&*dialect, "SELECT * FORM users");
        assert!(result.is_err());
    }
}
```

### Integration Tests

```bash
# E2E LSP 테스트
./scripts/test-lsp-e2e.py --db postgresql
./scripts/test-lsp-e2e.py --db mysql
./scripts/test-lsp-e2e.py --db all
```

### Emacs Integration Tests

```elisp
;; test/dbear-lsp-test.el
(ert-deftest dbear-lsp-completion-test ()
  "Test LSP completion in dbear-query-mode."
  (with-temp-buffer
    (dbear-query-mode)
    (insert "SELECT * FROM ")
    (should (dbear-lsp--get-completions))))
```

---

## Success Metrics

| Metric | Target |
|--------|--------|
| SQL Dialects Supported | 14 (sqlparser-rs) |
| Drivers Covered | 100+ (of 130) |
| Completion Latency | < 100ms |
| Diagnostics Latency | < 200ms |
| Memory Usage | < 50MB |

---

## References

- [tower-lsp](https://github.com/ebkalderon/tower-lsp)
- [sqlparser-rs](https://github.com/apache/datafusion-sqlparser-rs)
- [tree-sitter](https://tree-sitter.github.io/tree-sitter/)
- [LSP Specification](https://microsoft.github.io/language-server-protocol/)
- [DBeaver SQL Analysis](./DBEAVER_SQL_ANALYSIS.md)
- [Query Languages Research](./QUERY_LANGUAGES.md)
