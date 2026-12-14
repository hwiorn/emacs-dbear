use std::collections::HashMap;
use std::sync::Arc;

use serde::{Deserialize, Serialize};
use tokio::sync::RwLock;
use tower_lsp::jsonrpc::Result;
use tower_lsp::lsp_types::*;
use tower_lsp::{Client, LanguageServer};

use super::completion::{CompletionProvider, SchemaContext};
use super::diagnostics::DiagnosticsProvider;
use super::document::DocumentManager;
use super::formatter::SqlFormatter;
use crate::schema::types::{ColumnInfo, TableInfo, TableType};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SetSchemaParams {
    pub uri: String,
    pub tables: Vec<TableInfoParams>,
    #[serde(default)]
    pub driver_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TableInfoParams {
    pub name: String,
    pub schema: Option<String>,
    pub columns: Vec<ColumnInfoParams>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ColumnInfoParams {
    pub name: String,
    pub data_type: String,
    pub nullable: bool,
    #[serde(default)]
    pub is_primary_key: bool,
    #[serde(default)]
    pub is_foreign_key: bool,
    #[serde(default)]
    pub comment: Option<String>,
}

pub struct DbearLanguageServer {
    client: Client,
    documents: Arc<DocumentManager>,
    schemas: Arc<RwLock<HashMap<String, SchemaContext>>>,
    drivers: Arc<RwLock<HashMap<String, String>>>,
}

impl DbearLanguageServer {
    pub fn new(client: Client) -> Self {
        Self {
            client,
            documents: Arc::new(DocumentManager::new()),
            schemas: Arc::new(RwLock::new(HashMap::new())),
            drivers: Arc::new(RwLock::new(HashMap::new())),
        }
    }

    fn normalize_uri_key(raw: &str) -> String {
        if let Ok(url) = Url::parse(raw) {
            return url.to_string();
        }
        if let Some(path) = raw.strip_prefix("file://") {
            if let Ok(url) = Url::from_file_path(path) {
                return url.to_string();
            }
        }
        raw.to_string()
    }

    async fn publish_diagnostics(&self, uri: Url) {
        if let Some(doc) = self.documents.get(&uri) {
            let key = Self::normalize_uri_key(uri.as_str());
            let schema = self.schemas.read().await.get(&key).cloned();
            let diagnostics = DiagnosticsProvider::analyze_with_schema(
                &doc.text(),
                doc.dialect(),
                schema.as_ref(),
            );
            self.client
                .publish_diagnostics(uri, diagnostics, Some(doc.version))
                .await;
        }
    }

    async fn get_schema_for_uri(&self, uri: &str) -> Option<SchemaContext> {
        let key = Self::normalize_uri_key(uri);
        self.schemas.read().await.get(&key).cloned()
    }

    pub async fn set_schema(&self, params: SetSchemaParams) {
        let tables: Vec<TableInfo> = params
            .tables
            .into_iter()
            .map(|t| TableInfo {
                name: t.name,
                schema: t.schema,
                catalog: None,
                table_type: TableType::Table,
                columns: t
                    .columns
                    .into_iter()
                    .enumerate()
                    .map(|(i, c)| ColumnInfo {
                        name: c.name,
                        data_type: c.data_type,
                        nullable: c.nullable,
                        ordinal_position: (i + 1) as i32,
                        default_value: None,
                        is_primary_key: c.is_primary_key,
                        is_foreign_key: c.is_foreign_key,
                        comment: c.comment,
                    })
                    .collect(),
                comment: None,
            })
            .collect();

        let norm_key = Self::normalize_uri_key(&params.uri);
        let parsed_url = Url::parse(&norm_key).ok();

        let schema_ctx = SchemaContext { tables };
        self.schemas
            .write()
            .await
            .insert(norm_key.clone(), schema_ctx);

        if let Some(driver_id) = params.driver_id.filter(|d| !d.is_empty()) {
            self.drivers
                .write()
                .await
                .insert(norm_key, driver_id.clone());
            if let Some(ref uri) = parsed_url {
                self.documents.set_driver(uri, driver_id);
            }
        }

        if let Some(uri) = parsed_url {
            self.publish_diagnostics(uri).await;
        }
    }
}

#[tower_lsp::async_trait]
impl LanguageServer for DbearLanguageServer {
    async fn initialize(&self, _: InitializeParams) -> Result<InitializeResult> {
        Ok(InitializeResult {
            capabilities: ServerCapabilities {
                text_document_sync: Some(TextDocumentSyncCapability::Kind(
                    TextDocumentSyncKind::FULL,
                )),
                completion_provider: Some(CompletionOptions {
                    trigger_characters: Some(vec![
                        ".".to_string(),
                        " ".to_string(),
                        "(".to_string(),
                        ",".to_string(),
                    ]),
                    resolve_provider: Some(false),
                    ..Default::default()
                }),
                hover_provider: Some(HoverProviderCapability::Simple(true)),
                document_formatting_provider: Some(OneOf::Left(true)),
                document_range_formatting_provider: Some(OneOf::Left(true)),
                ..Default::default()
            },
            server_info: Some(ServerInfo {
                name: "dbear-lsp".to_string(),
                version: Some(env!("CARGO_PKG_VERSION").to_string()),
            }),
        })
    }

    async fn initialized(&self, _: InitializedParams) {
        self.client
            .log_message(MessageType::INFO, "DBear LSP server initialized")
            .await;
    }

    async fn shutdown(&self) -> Result<()> {
        Ok(())
    }

    async fn did_open(&self, params: DidOpenTextDocumentParams) {
        let uri = params.text_document.uri;
        let text = params.text_document.text;
        let version = params.text_document.version;

        self.documents.open(uri.clone(), text, version);
        let key = Self::normalize_uri_key(uri.as_str());
        if let Some(driver_id) = self.drivers.read().await.get(&key).cloned() {
            self.documents.set_driver(&uri, driver_id);
        }
        self.publish_diagnostics(uri).await;
    }

    async fn did_change(&self, params: DidChangeTextDocumentParams) {
        let uri = params.text_document.uri;
        let version = params.text_document.version;

        if let Some(change) = params.content_changes.into_iter().next() {
            self.documents.update(&uri, change.text, version);
            self.publish_diagnostics(uri).await;
        }
    }

    async fn did_close(&self, params: DidCloseTextDocumentParams) {
        let uri = params.text_document.uri;
        let key = Self::normalize_uri_key(uri.as_str());
        self.documents.close(&uri);
        self.schemas.write().await.remove(&key);
        self.drivers.write().await.remove(&key);
        self.client.publish_diagnostics(uri, vec![], None).await;
    }

    async fn completion(&self, params: CompletionParams) -> Result<Option<CompletionResponse>> {
        let uri = &params.text_document_position.text_document.uri;
        let position = params.text_document_position.position;

        let Some(doc) = self.documents.get(uri) else {
            return Ok(None);
        };

        let offset = doc.position_to_offset(position);
        let text = doc.text();
        let dialect = doc.dialect();

        let schema = self.get_schema_for_uri(uri.as_str()).await;
        let items =
            CompletionProvider::get_completions_with_schema(&text, offset, dialect, schema.as_ref());

        Ok(Some(CompletionResponse::Array(items)))
    }

    async fn hover(&self, params: HoverParams) -> Result<Option<Hover>> {
        let uri = &params.text_document_position_params.text_document.uri;
        let position = params.text_document_position_params.position;

        let Some(doc) = self.documents.get(uri) else {
            return Ok(None);
        };

        let offset = doc.position_to_char_offset(position);
        let text = doc.text();
        let dialect = doc.dialect();

        let word = Self::get_word_at_offset(&text, offset);
        if word.is_empty() {
            return Ok(None);
        }

        let word_upper = word.to_uppercase();

        if let Some((table_part, column_part)) = Self::get_qualified_name_at_offset(&text, offset) {
            if let Some(schema) = self.get_schema_for_uri(uri.as_str()).await {
                let referenced_tables = CompletionProvider::find_tables_in_query(&text);
                let table = CompletionProvider::resolve_table_alias(
                    &table_part,
                    &referenced_tables,
                    &schema.tables,
                )
                .or_else(|| {
                    schema
                        .tables
                        .iter()
                        .find(|t| t.name.eq_ignore_ascii_case(&table_part))
                });

                if let Some(table) = table {
                    if let Some(col) = table
                        .columns
                        .iter()
                        .find(|c| c.name.eq_ignore_ascii_case(&column_part))
                    {
                        return Ok(Some(Hover {
                            contents: HoverContents::Markup(MarkupContent {
                                kind: MarkupKind::Markdown,
                                value: Self::format_column_hover(&table.name, col),
                            }),
                            range: None,
                        }));
                    }
                }
            }
        }

        if let Some(schema) = self.get_schema_for_uri(uri.as_str()).await {
            if let Some(table) = schema
                .tables
                .iter()
                .find(|t| t.name.eq_ignore_ascii_case(&word))
            {
                return Ok(Some(Hover {
                    contents: HoverContents::Markup(MarkupContent {
                        kind: MarkupKind::Markdown,
                        value: Self::format_table_hover(table),
                    }),
                    range: None,
                }));
            }

            let referenced_tables = CompletionProvider::find_tables_in_query(&text);
            for table_ref in &referenced_tables {
                if let Some(table) = schema
                    .tables
                    .iter()
                    .find(|t| t.name.eq_ignore_ascii_case(table_ref))
                {
                    if let Some(col) = table
                        .columns
                        .iter()
                        .find(|c| c.name.eq_ignore_ascii_case(&word))
                    {
                        return Ok(Some(Hover {
                            contents: HoverContents::Markup(MarkupContent {
                                kind: MarkupKind::Markdown,
                                value: Self::format_column_hover(&table.name, col),
                            }),
                            range: None,
                        }));
                    }
                }
            }
        }

        if dialect.keywords().contains(&word_upper.as_str()) {
            return Ok(Some(Hover {
                contents: HoverContents::Markup(MarkupContent {
                    kind: MarkupKind::Markdown,
                    value: format!("**{}** - {} keyword", word_upper, dialect.name()),
                }),
                range: None,
            }));
        }

        if dialect.builtin_functions().contains(&word_upper.as_str()) {
            return Ok(Some(Hover {
                contents: HoverContents::Markup(MarkupContent {
                    kind: MarkupKind::Markdown,
                    value: format!("**{}()** - {} built-in function", word_upper, dialect.name()),
                }),
                range: None,
            }));
        }

        Ok(None)
    }

    async fn formatting(
        &self,
        params: DocumentFormattingParams,
    ) -> Result<Option<Vec<TextEdit>>> {
        let uri = &params.text_document.uri;

        let Some(doc) = self.documents.get(uri) else {
            return Ok(None);
        };

        let text = doc.text();
        let formatted = SqlFormatter::format(&text);

        if formatted == text {
            return Ok(None);
        }

        let line_count = text.lines().count() as u32;
        let last_line_len = text.lines().last().map(|l| l.len()).unwrap_or(0) as u32;

        Ok(Some(vec![TextEdit {
            range: Range {
                start: Position {
                    line: 0,
                    character: 0,
                },
                end: Position {
                    line: line_count,
                    character: last_line_len,
                },
            },
            new_text: formatted,
        }]))
    }

    async fn range_formatting(
        &self,
        params: DocumentRangeFormattingParams,
    ) -> Result<Option<Vec<TextEdit>>> {
        let uri = &params.text_document.uri;

        let Some(doc) = self.documents.get(uri) else {
            return Ok(None);
        };

        let text = doc.text();
        let raw_start = doc.position_to_byte_offset(params.range.start);
        let raw_end = doc.position_to_byte_offset(params.range.end);
        let (start_offset, end_offset) = if raw_start <= raw_end {
            (raw_start, raw_end)
        } else {
            (raw_end, raw_start)
        };

        let selected_text = &text[start_offset..end_offset.min(text.len())];
        let formatted = SqlFormatter::format(selected_text);

        if formatted == selected_text {
            return Ok(None);
        }

        Ok(Some(vec![TextEdit {
            range: params.range,
            new_text: formatted,
        }]))
    }
}

impl DbearLanguageServer {
    fn get_word_at_offset(text: &str, offset: usize) -> String {
        let chars: Vec<char> = text.chars().collect();
        let mut start = offset;
        let mut end = offset;

        while start > 0 && (chars[start - 1].is_alphanumeric() || chars[start - 1] == '_') {
            start -= 1;
        }

        while end < chars.len() && (chars[end].is_alphanumeric() || chars[end] == '_') {
            end += 1;
        }

        chars[start..end].iter().collect()
    }

    fn get_qualified_name_at_offset(text: &str, offset: usize) -> Option<(String, String)> {
        let chars: Vec<char> = text.chars().collect();
        if offset >= chars.len() {
            return None;
        }

        let mut start = offset;
        let mut end = offset;

        while start > 0 && (chars[start - 1].is_alphanumeric() || chars[start - 1] == '_' || chars[start - 1] == '.') {
            start -= 1;
        }

        while end < chars.len() && (chars[end].is_alphanumeric() || chars[end] == '_') {
            end += 1;
        }

        let qualified: String = chars[start..end].iter().collect();
        let parts: Vec<&str> = qualified.split('.').collect();

        if parts.len() == 2 && !parts[0].is_empty() && !parts[1].is_empty() {
            Some((parts[0].to_string(), parts[1].to_string()))
        } else {
            None
        }
    }

    fn format_table_hover(table: &TableInfo) -> String {
        let mut lines = vec![format!("**Table: {}**", table.qualified_name())];

        if let Some(comment) = &table.comment {
            lines.push(String::new());
            lines.push(format!("_{}_", comment));
        }

        if !table.columns.is_empty() {
            lines.push(String::new());
            lines.push("| Column | Type | Nullable |".to_string());
            lines.push("|--------|------|----------|".to_string());

            for col in table.columns.iter().take(10) {
                let nullable = if col.nullable { "YES" } else { "NO" };
                lines.push(format!("| {} | {} | {} |", col.name, col.display_type(), nullable));
            }

            if table.columns.len() > 10 {
                lines.push(format!("| ... | ({} more columns) | |", table.columns.len() - 10));
            }
        }

        lines.join("\n")
    }

    fn format_column_hover(table_name: &str, col: &ColumnInfo) -> String {
        let mut lines = vec![format!("**{}.{}**", table_name, col.name)];

        lines.push(String::new());
        lines.push(format!("- **Type**: {}", col.display_type()));
        lines.push(format!("- **Nullable**: {}", if col.nullable { "YES" } else { "NO" }));

        if col.is_primary_key {
            lines.push("- **Primary Key**: YES".to_string());
        }
        if col.is_foreign_key {
            lines.push("- **Foreign Key**: YES".to_string());
        }
        if let Some(default) = &col.default_value {
            lines.push(format!("- **Default**: {}", default));
        }
        if let Some(comment) = &col.comment {
            lines.push(String::new());
            lines.push(format!("_{}_", comment));
        }

        lines.join("\n")
    }
}

pub const DEFAULT_LSP_PORT: u16 = 9257;
pub const DEFAULT_LSP_HOST: &str = "127.0.0.1";

pub async fn run_lsp_server_stdio() {
    let stdin = tokio::io::stdin();
    let stdout = tokio::io::stdout();

    let (service, socket) = tower_lsp::LspService::build(DbearLanguageServer::new)
        .custom_method("dbear/setSchema", DbearLanguageServer::handle_set_schema)
        .finish();
    tower_lsp::Server::new(stdin, stdout, socket)
        .serve(service)
        .await;
}

pub async fn run_lsp_server_tcp(host: &str, port: u16) -> std::io::Result<()> {
    let addr = format!("{}:{}", host, port);
    let listener = tokio::net::TcpListener::bind(&addr).await?;
    tracing::info!("LSP server listening on {}", addr);

    loop {
        let (stream, addr) = listener.accept().await?;
        tracing::info!("LSP client connected from {}", addr);

        tokio::spawn(async move {
            let (read, write) = tokio::io::split(stream);
            let (service, socket) = tower_lsp::LspService::build(DbearLanguageServer::new)
                .custom_method("dbear/setSchema", DbearLanguageServer::handle_set_schema)
                .finish();
            tower_lsp::Server::new(read, write, socket)
                .serve(service)
                .await;
            tracing::info!("LSP client disconnected: {}", addr);
        });
    }
}

impl DbearLanguageServer {
    async fn handle_set_schema(&self, params: SetSchemaParams) -> Result<()> {
        self.set_schema(params).await;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_get_word_at_offset() {
        let text = "SELECT * FROM users WHERE id = 1";
        let kr_doc = crate::lsp::document::Document::new(
            Url::parse("file:///hover_kr.sql").unwrap(),
            "SELECT '한글한글', id".to_string(),
            1,
        );
        // "SELECT '한글한글', id" -> 'i' of 'id' is at UTF-16 col 15
        let char_off = kr_doc.position_to_char_offset(Position { line: 0, character: 15 });
        assert_eq!(DbearLanguageServer::get_word_at_offset(&kr_doc.text(), char_off), "id");
        
        assert_eq!(DbearLanguageServer::get_word_at_offset(text, 0), "SELECT");
        assert_eq!(DbearLanguageServer::get_word_at_offset(text, 3), "SELECT");
        assert_eq!(DbearLanguageServer::get_word_at_offset(text, 14), "users");
        assert_eq!(DbearLanguageServer::get_word_at_offset(text, 7), "");
    }

    #[test]
    fn test_get_qualified_name_at_offset() {
        let text = "SELECT u.id FROM users u";
        //          0123456789...
        //                 u.id = positions 7,8,9,10
        
        assert_eq!(
            DbearLanguageServer::get_qualified_name_at_offset(text, 10),
            Some(("u".to_string(), "id".to_string()))
        );
        assert_eq!(
            DbearLanguageServer::get_qualified_name_at_offset(text, 9),
            Some(("u".to_string(), "id".to_string()))
        );
        assert_eq!(
            DbearLanguageServer::get_qualified_name_at_offset(text, 0),
            None
        );
        assert_eq!(
            DbearLanguageServer::get_qualified_name_at_offset(text, 14),
            None
        );
    }

    #[test]
    fn test_format_table_hover() {
        let table = TableInfo {
            name: "users".to_string(),
            schema: Some("public".to_string()),
            catalog: None,
            table_type: TableType::Table,
            columns: vec![
                ColumnInfo {
                    name: "id".to_string(),
                    data_type: "INTEGER".to_string(),
                    nullable: false,
                    ordinal_position: 1,
                    default_value: None,
                    is_primary_key: true,
                    is_foreign_key: false,
                    comment: None,
                },
                ColumnInfo {
                    name: "name".to_string(),
                    data_type: "VARCHAR(255)".to_string(),
                    nullable: true,
                    ordinal_position: 2,
                    default_value: None,
                    is_primary_key: false,
                    is_foreign_key: false,
                    comment: None,
                },
            ],
            comment: Some("User accounts".to_string()),
        };

        let hover = DbearLanguageServer::format_table_hover(&table);
        assert!(hover.contains("**Table: public.users**"));
        assert!(hover.contains("_User accounts_"));
        assert!(hover.contains("| id | INTEGER NOT NULL | NO |"));
        assert!(hover.contains("| name | VARCHAR(255) | YES |"));
    }

    #[test]
    fn test_format_column_hover() {
        let col = ColumnInfo {
            name: "email".to_string(),
            data_type: "VARCHAR(255)".to_string(),
            nullable: false,
            ordinal_position: 3,
            default_value: Some("''".to_string()),
            is_primary_key: false,
            is_foreign_key: false,
            comment: Some("User email address".to_string()),
        };

        let hover = DbearLanguageServer::format_column_hover("users", &col);
        assert!(hover.contains("**users.email**"));
        assert!(hover.contains("**Type**: VARCHAR(255)"));
        assert!(hover.contains("**Nullable**: NO"));
        assert!(hover.contains("**Default**: ''"));
        assert!(hover.contains("_User email address_"));
    }
}
