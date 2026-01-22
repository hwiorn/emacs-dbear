# DBeaver SQL Completion & AI Assistant Analysis

This document analyzes DBeaver's SQL completion and AI assistant implementation for reference in DBear's LSP design.

## Overview

DBeaver uses a **dual-mode** approach for SQL intelligence:
1. **Traditional Completion** - JSQLParser + custom semantic analysis
2. **AI Assistant** - OpenAI/Copilot integration for natural language to SQL

---

## 1. SQL Completion Architecture

### Core Components

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                    DBeaver SQL Completion Stack                              │
├─────────────────────────────────────────────────────────────────────────────┤
│                                                                              │
│  ┌─────────────────────────────────────────────────────────────────────┐    │
│  │                    UI Layer (Eclipse RCP)                            │    │
│  │  SQLCompletionProcessor → SQLCompletionProposal                      │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
│                                 │                                            │
│  ┌──────────────────────────────▼──────────────────────────────────────┐    │
│  │              SQLCompletionAnalyzer (Traditional Mode)                │    │
│  │  - Keyword completion (from SQLDialect)                              │    │
│  │  - Table/Column completion (from metadata)                           │    │
│  │  - JSQLParser for table alias detection                              │    │
│  │  - Hippie completion (word-based fallback)                           │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
│                                 │                                            │
│  ┌──────────────────────────────▼──────────────────────────────────────┐    │
│  │           SQLQueryCompletionAnalyzer (Semantic Mode)                 │    │
│  │  - ANTLR4-based SQL parsing (model.lsm module)                       │    │
│  │  - Full semantic analysis                                            │    │
│  │  - Context-aware completions                                         │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
│                                 │                                            │
│  ┌──────────────────────────────▼──────────────────────────────────────┐    │
│  │                    Data Sources                                      │    │
│  │  ┌─────────────┐  ┌─────────────┐  ┌─────────────┐                  │    │
│  │  │ SQLDialect  │  │ DBMetadata  │  │ JSQLParser  │                  │    │
│  │  │ (keywords)  │  │ (schema)    │  │ (aliases)   │                  │    │
│  │  └─────────────┘  └─────────────┘  └─────────────┘                  │    │
│  └─────────────────────────────────────────────────────────────────────┘    │
│                                                                              │
└─────────────────────────────────────────────────────────────────────────────┘
```

### Key Files

| File | Purpose |
|------|---------|
| `model.sql/completion/SQLCompletionAnalyzer.java` | Main completion logic (traditional) |
| `model.sql/semantics/completion/SQLQueryCompletionAnalyzer.java` | Semantic completion |
| `model.sql/semantics/completion/SQLQueryCompletionContext.java` | Context resolution |
| `model.lsp/DBLTextDocumentService.java` | LSP server implementation |

### Parsing Strategy

DBeaver uses **two parsers**:

1. **JSQLParser** (net.sf.jsqlparser)
   - Used for: Table alias detection, query structure analysis
   - Limitation: Not all SQL dialects supported
   
2. **ANTLR4** (model.lsm module)
   - Used for: Full semantic analysis, syntax inspection
   - Custom SQL grammar for each dialect

### Completion Types

```java
public enum SQLQueryCompletionItemKind {
    RESERVED,              // SQL keywords
    SCHEMA,                // Database schemas
    CATALOG,               // Database catalogs
    NEW_TABLE_NAME,        // Table being defined
    USED_TABLE_NAME,       // Referenced table
    RELATED_TABLE_NAME,    // FK-related table
    TABLE_COLUMN_NAME,     // Column reference
    DERIVED_COLUMN_NAME,   // Computed column
    SUBQUERY_ALIAS,        // Subquery alias
    COMPOSITE_FIELD_NAME,  // Struct field
    JOIN_CONDITION,        // Auto-generated JOIN ON
    PROCEDURE,             // Stored procedure
    UNKNOWN
}
```

---

## 2. LSP Server Implementation

DBeaver has a built-in LSP server (`org.jkiss.dbeaver.model.lsp`):

### Supported LSP Features

| Feature | Implementation |
|---------|---------------|
| `textDocument/completion` | ✅ Full support |
| `textDocument/formatting` | ✅ SQLFormatterTokenized |
| `textDocument/semanticTokens` | ✅ Keyword/String highlighting |
| `textDocument/hover` | ❌ Not implemented |
| `textDocument/definition` | ❌ Not implemented |
| `textDocument/references` | ❌ Not implemented |

### LSP Document Management

```java
// DBLTextDocumentService.java
public class DBLTextDocumentService implements TextDocumentService {
    private final Map<String, ContextAwareDocument> documentCache;
    
    // Each document tracks:
    // - DataSource connection
    // - ExecutionContext
    // - SyntaxManager (dialect-specific)
    // - RuleManager (tokenization rules)
}
```

---

## 3. AI Assistant Architecture

### Core Components

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                       DBeaver AI Assistant                                   │
├─────────────────────────────────────────────────────────────────────────────┤
│                                                                              │
│  ┌─────────────────────────────────────────────────────────────────────┐    │
│  │                    AIAssistant Interface                             │    │
│  │  generateText(context, systemPrompt, messages) → AIAssistantResponse │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
│                                 │                                            │
│  ┌──────────────────────────────▼──────────────────────────────────────┐    │
│  │                    AIEngine Implementations                          │    │
│  │  ┌─────────────────┐  ┌─────────────────┐                           │    │
│  │  │  OpenAIEngine   │  │  CopilotEngine  │                           │    │
│  │  │  - GPT-4/5      │  │  - GitHub Auth  │                           │    │
│  │  │  - Streaming    │  │  - VS Code API  │                           │    │
│  │  └─────────────────┘  └─────────────────┘                           │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
│                                 │                                            │
│  ┌──────────────────────────────▼──────────────────────────────────────┐    │
│  │                    Context Generation                                │    │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────┐      │    │
│  │  │AIDatabaseContext│  │AISchemaGenerator│  │AIPromptGenerator│      │    │
│  │  │ - DataSource    │  │ - DDL generation│  │ - System prompt │      │    │
│  │  │ - Scope         │  │ - Table schemas │  │ - Instructions  │      │    │
│  │  │ - Entities      │  │                 │  │                 │      │    │
│  │  └─────────────────┘  └─────────────────┘  └─────────────────┘      │    │
│  └─────────────────────────────────────────────────────────────────────┘    │
│                                                                              │
└─────────────────────────────────────────────────────────────────────────────┘
```

### AI Engine Interface

```java
public interface AIEngine<PROPS extends AIEngineProperties> {
    List<AIModel> getModels(DBRProgressMonitor monitor);
    
    AIEngineResponse requestCompletion(
        DBRProgressMonitor monitor,
        AIEngineRequest request
    );
    
    void requestCompletionStream(
        DBRProgressMonitor monitor,
        AIEngineRequest request,
        AIEngineResponseConsumer listener
    );
    
    int getContextWindowSize(DBRProgressMonitor monitor);
}
```

### Database Context for AI

```java
public class AIDatabaseContext {
    private final DBSLogicalDataSource dataSource;
    private final AIDatabaseScope scope;  // CURRENT_SCHEMA, CURRENT_DATABASE, CUSTOM
    private final List<DBSObject> customEntities;
    private final DBCExecutionContext executionContext;
    
    // Provides schema information to AI for SQL generation
    public DBSObjectContainer getScopeObject();
}
```

### AI Function Calling

DBeaver supports OpenAI function calling for structured operations:

```java
public interface AIFunction {
    String getId();
    String getDescription();
    List<Parameter> getParameters();
    AIFunctionResult execute(AIFunctionContext context, Map<String, Object> args);
}
```

---

## 4. Key Insights for DBear

### What DBeaver Does Well

1. **Dialect-aware completion** - Each SQLDialect provides keywords, quote chars, separators
2. **Schema-aware** - Uses live metadata for table/column completion
3. **Alias tracking** - JSQLParser extracts table aliases from current query
4. **Context sensitivity** - Different completions after SELECT, FROM, WHERE, etc.
5. **AI integration** - Clean separation between completion engine and AI providers

### What We Can Improve

1. **LSP-first design** - DBeaver's LSP is an afterthought; we can design for it
2. **Rust performance** - Parsing in Rust (sqlparser) vs Java
3. **NoSQL support** - DBeaver's completion is SQL-focused; we can add tree-sitter
4. **Unified architecture** - Single LSP server for all languages

---

## 5. Recommended DBear Architecture

Based on DBeaver analysis + Rust ecosystem:

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                           Emacs                                              │
│  ┌─────────────────────────────────────────────────────────────────────┐    │
│  │  lsp-mode / eglot  ←→  dbear-query-mode                              │    │
│  └──────────────────────────────┬──────────────────────────────────────┘    │
└─────────────────────────────────┼────────────────────────────────────────────┘
                                  │ LSP Protocol (JSON-RPC)
                                  ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                    dbear-core (Rust) - tower-lsp                             │
│  ┌─────────────────────────────────────────────────────────────────────┐    │
│  │                    Language Dispatcher                               │    │
│  │  connection_id → dialect → appropriate parser                        │    │
│  └──────────┬──────────────────┬──────────────────┬────────────────────┘    │
│             │                  │                  │                          │
│             ▼                  ▼                  ▼                          │
│  ┌──────────────────┐  ┌──────────────┐  ┌──────────────────┐               │
│  │ sqlparser-rs     │  │ tree-sitter  │  │ tree-sitter      │               │
│  │ (SQL dialects)   │  │ (MongoDB)    │  │ (Cypher/Gremlin) │               │
│  │                  │  │              │  │                  │               │
│  │ Dialects:        │  │ JSON-like    │  │ Graph queries    │               │
│  │ - PostgreSQL     │  │ query syntax │  │                  │               │
│  │ - MySQL          │  │              │  │                  │               │
│  │ - SQLite         │  │              │  │                  │               │
│  │ - T-SQL          │  │              │  │                  │               │
│  │ - ClickHouse     │  │              │  │                  │               │
│  │ - DuckDB         │  │              │  │                  │               │
│  └────────┬─────────┘  └──────┬───────┘  └────────┬─────────┘               │
│           └───────────────────┴───────────────────┘                          │
│                               │                                              │
│  ┌────────────────────────────▼────────────────────────────────────────┐    │
│  │                    Schema Provider                                   │    │
│  │  - Tables, Columns, Functions from dbear-jdbc                        │    │
│  │  - Cached metadata with invalidation                                 │    │
│  └─────────────────────────────────────────────────────────────────────┘    │
│                               │                                              │
│  ┌────────────────────────────▼────────────────────────────────────────┐    │
│  │                    AI Integration (Future)                           │    │
│  │  - OpenAI / Claude / Local LLM                                       │    │
│  │  - Schema context generation (like DBeaver's AISchemaGenerator)      │    │
│  │  - Natural language to SQL                                           │    │
│  └─────────────────────────────────────────────────────────────────────┘    │
└─────────────────────────────────────────────────────────────────────────────┘
```

### Implementation Priority

| Phase | Feature | Reference |
|-------|---------|-----------|
| 1 | Basic SQL completion (keywords) | SQLDialect keywords |
| 2 | Schema-aware completion | DBMetadata → Schema Provider |
| 3 | Context-aware completion | SQLQueryCompletionContext |
| 4 | SQL formatting | SQLFormatterTokenized |
| 5 | Diagnostics (syntax errors) | ANTLR4 error listener |
| 6 | AI Assistant | AIEngine interface |

---

## 6. References

- DBeaver source: `references/dbeaver/plugins/`
- Key modules:
  - `org.jkiss.dbeaver.model.sql` - SQL model & completion
  - `org.jkiss.dbeaver.model.lsp` - LSP server
  - `org.jkiss.dbeaver.model.lsm` - Language semantic model (ANTLR)
  - `org.jkiss.dbeaver.model.ai` - AI assistant
  - `org.jkiss.dbeaver.ui.editors.sql` - UI components
