#![allow(dead_code)]

use tower_lsp::lsp_types::{
    CompletionItem, CompletionItemKind, CompletionItemLabelDetails, Documentation,
    InsertTextFormat, MarkupContent, MarkupKind,
};

use super::dialect::DialectType;

pub use crate::schema::types::{ColumnInfo, TableInfo};

pub struct CompletionProvider;

#[derive(Clone)]
pub struct SchemaContext {
    pub tables: Vec<TableInfo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CompletionContext {
    Start,
    AfterSelect,
    AfterFrom,
    AfterWhere,
    AfterJoin,
    AfterOn,
    AfterGroupBy,
    AfterOrderBy,
    AfterInsertInto,
    AfterUpdate,
    AfterSet,
    AfterCreate,
    AfterDrop,
    AfterAlter,
    Unknown,
}

impl CompletionProvider {
    pub fn get_completions(text: &str, offset: usize, dialect: DialectType) -> Vec<CompletionItem> {
        Self::get_completions_with_schema(text, offset, dialect, None)
    }

    pub fn get_completions_with_schema(
        text: &str,
        offset: usize,
        dialect: DialectType,
        schema: Option<&SchemaContext>,
    ) -> Vec<CompletionItem> {
        let stmt = Self::current_statement_slice(text, offset);
        let context = Self::determine_context(text, offset);
        let prefix = Self::get_word_prefix(text, offset);
        let table_alias = Self::get_table_alias_before_dot(text, offset);

        let mut items = Vec::new();

        items.extend(Self::keyword_completions(dialect, context, &prefix));
        items.extend(Self::function_completions(dialect, &prefix));

        if let Some(schema_ctx) = schema {
            match context {
                CompletionContext::AfterFrom
                | CompletionContext::AfterJoin
                | CompletionContext::AfterInsertInto
                | CompletionContext::AfterUpdate => {
                    items.extend(Self::table_completions(&schema_ctx.tables, &prefix));
                }
                CompletionContext::AfterSelect
                | CompletionContext::AfterWhere
                | CompletionContext::AfterOn
                | CompletionContext::AfterGroupBy
                | CompletionContext::AfterOrderBy
                | CompletionContext::AfterSet => {
                    if let Some(alias) = &table_alias {
                        if let Some(table) =
                            Self::resolve_table_alias_in_query(alias, stmt, &schema_ctx.tables)
                        {
                            items.extend(Self::column_completions(
                                &table.columns,
                                &prefix,
                                Some(&table.name),
                            ));
                        }
                    } else {
                        let referenced_tables = Self::find_tables_in_query(stmt);
                        for table_ref in &referenced_tables {
                            if let Some(table) = schema_ctx
                                .tables
                                .iter()
                                .find(|t| t.name.eq_ignore_ascii_case(table_ref))
                            {
                                items.extend(Self::column_completions(
                                    &table.columns,
                                    &prefix,
                                    Some(&table.name),
                                ));
                            }
                        }
                    }
                }
                _ => {}
            }
        }

        items
    }

    fn determine_context(text: &str, offset: usize) -> CompletionContext {
        let clamped = offset.min(text.len());
        let text_before = Self::current_statement_slice(&text[..clamped], clamped);
        let cleaned = Self::strip_sql_comments_and_strings(text_before);
        let upper = cleaned.to_uppercase();
        let tokens: Vec<&str> = upper.split_whitespace().collect();

        if tokens.is_empty() {
            return CompletionContext::Start;
        }

        for token in tokens.iter().rev() {
            if token.chars().all(|c| c.is_ascii_punctuation()) {
                continue;
            }

            match *token {
                "SELECT" | "DISTINCT" | "ALL" => return CompletionContext::AfterSelect,
                "FROM" => return CompletionContext::AfterFrom,
                "WHERE" | "AND" | "OR" => return CompletionContext::AfterWhere,
                "JOIN" | "INNER" | "LEFT" | "RIGHT" | "FULL" | "CROSS" | "OUTER" => {
                    return CompletionContext::AfterJoin;
                }
                "ON" => return CompletionContext::AfterOn,
                "BY" if Self::is_after_group_by(&tokens) => return CompletionContext::AfterGroupBy,
                "BY" if Self::is_after_order_by(&tokens) => return CompletionContext::AfterOrderBy,
                "INTO" => return CompletionContext::AfterInsertInto,
                "UPDATE" => return CompletionContext::AfterUpdate,
                "SET" => return CompletionContext::AfterSet,
                "CREATE" => return CompletionContext::AfterCreate,
                "DROP" => return CompletionContext::AfterDrop,
                "ALTER" => return CompletionContext::AfterAlter,
                _ => continue,
            }
        }

        CompletionContext::Unknown
    }

    #[allow(dead_code)]
    fn is_after_from(tokens: &[&str]) -> bool {
        tokens.iter().any(|t| *t == "FROM")
    }

    /// Extract the single SQL statement containing `offset` (bounded by `;` outside quotes and comments).
    pub fn current_statement_slice(text: &str, offset: usize) -> &str {
        let clamped = offset.min(text.len());
        let bytes = text.as_bytes();
        let mut stmt_start = 0usize;
        let mut stmt_end = text.len();
        let mut in_single = false;
        let mut in_double = false;
        let mut in_line_comment = false;
        let mut block_comment_depth = 0usize;
        let mut i = 0usize;
        while i < bytes.len() {
            if in_line_comment {
                if bytes[i] == b'\n' {
                    in_line_comment = false;
                }
                i += 1;
                continue;
            }
            if block_comment_depth > 0 {
                if i + 1 < bytes.len() && bytes[i] == b'/' && bytes[i + 1] == b'*' {
                    block_comment_depth += 1;
                    i += 2;
                    continue;
                }
                if i + 1 < bytes.len() && bytes[i] == b'*' && bytes[i + 1] == b'/' {
                    block_comment_depth -= 1;
                    i += 2;
                    continue;
                }
                i += 1;
                continue;
            }
            match bytes[i] {
                b'-' if !in_single && !in_double && i + 1 < bytes.len() && bytes[i + 1] == b'-' => {
                    in_line_comment = true;
                    i += 2;
                    continue;
                }
                b'/' if !in_single && !in_double && i + 1 < bytes.len() && bytes[i + 1] == b'*' => {
                    block_comment_depth = 1;
                    i += 2;
                    continue;
                }
                b'\'' if !in_double => {
                    if in_single && i + 1 < bytes.len() && bytes[i + 1] == b'\'' {
                        i += 2;
                        continue;
                    }
                    in_single = !in_single;
                }
                b'"' if !in_single => {
                    if in_double && i + 1 < bytes.len() && bytes[i + 1] == b'"' {
                        i += 2;
                        continue;
                    }
                    in_double = !in_double;
                }
                b';' if !in_single && !in_double => {
                    if i < clamped {
                        stmt_start = i + 1;
                    } else {
                        stmt_end = i;
                        break;
                    }
                }
                _ => {}
            }
            i += 1;
        }
        let s = stmt_start.min(stmt_end);
        &text[s..stmt_end]
    }

    /// Strip SQL line comments (`--`), block comments (`/* ... */`, nested), and single-quoted
    /// string literals (`'...'`) by replacing them with spaces (preserving newlines).
    /// Double-quoted (`"..."`) and backtick-quoted (`` `...` ``) identifiers are preserved.
    pub fn strip_sql_comments_and_strings(text: &str) -> String {
        let bytes = text.as_bytes();
        let mut out = Vec::with_capacity(bytes.len());
        let mut in_single = false;
        let mut in_double = false;
        let mut in_backtick = false;
        let mut in_line_comment = false;
        let mut block_comment_depth = 0usize;
        let mut i = 0usize;
        while i < bytes.len() {
            if in_line_comment {
                if bytes[i] == b'\n' {
                    in_line_comment = false;
                    out.push(b'\n');
                }
                i += 1;
                continue;
            }
            if block_comment_depth > 0 {
                if i + 1 < bytes.len() && bytes[i] == b'/' && bytes[i + 1] == b'*' {
                    block_comment_depth += 1;
                    i += 2;
                    continue;
                }
                if i + 1 < bytes.len() && bytes[i] == b'*' && bytes[i + 1] == b'/' {
                    block_comment_depth -= 1;
                    if block_comment_depth == 0 {
                        out.push(b' ');
                    }
                    i += 2;
                    continue;
                }
                if bytes[i] == b'\n' {
                    out.push(b'\n');
                }
                i += 1;
                continue;
            }
            if in_single {
                if bytes[i] == b'\'' {
                    if i + 1 < bytes.len() && bytes[i + 1] == b'\'' {
                        i += 2;
                        continue;
                    }
                    in_single = false;
                    out.push(b' ');
                }
                i += 1;
                continue;
            }
            if !in_double && !in_backtick {
                if i + 1 < bytes.len() && bytes[i] == b'-' && bytes[i + 1] == b'-' {
                    in_line_comment = true;
                    out.push(b' ');
                    i += 2;
                    continue;
                }
                if i + 1 < bytes.len() && bytes[i] == b'/' && bytes[i + 1] == b'*' {
                    block_comment_depth = 1;
                    out.push(b' ');
                    i += 2;
                    continue;
                }
                if bytes[i] == b'\'' {
                    in_single = true;
                    out.push(b' ');
                    i += 1;
                    continue;
                }
            }
            if bytes[i] == b'"' && !in_backtick {
                if in_double && i + 1 < bytes.len() && bytes[i + 1] == b'"' {
                    out.push(b'"');
                    out.push(b'"');
                    i += 2;
                    continue;
                }
                in_double = !in_double;
                out.push(b'"');
                i += 1;
                continue;
            }
            if bytes[i] == b'`' && !in_double {
                if in_backtick && i + 1 < bytes.len() && bytes[i + 1] == b'`' {
                    out.push(b'`');
                    out.push(b'`');
                    i += 2;
                    continue;
                }
                in_backtick = !in_backtick;
                out.push(b'`');
                i += 1;
                continue;
            }
            out.push(bytes[i]);
            i += 1;
        }
        String::from_utf8(out).unwrap_or_else(|_| text.to_string())
    }

    fn is_after_group_by(tokens: &[&str]) -> bool {
        tokens
            .iter()
            .rposition(|t| *t == "BY")
            .is_some_and(|idx| idx > 0 && tokens[idx - 1] == "GROUP")
    }

    fn is_after_order_by(tokens: &[&str]) -> bool {
        tokens
            .iter()
            .rposition(|t| *t == "BY")
            .is_some_and(|idx| idx > 0 && tokens[idx - 1] == "ORDER")
    }

    fn get_word_prefix(text: &str, offset: usize) -> String {
        let text_before = &text[..offset.min(text.len())];
        text_before
            .chars()
            .rev()
            .take_while(|c| c.is_alphanumeric() || *c == '_')
            .collect::<String>()
            .chars()
            .rev()
            .collect()
    }

    fn keyword_completions(
        dialect: DialectType,
        context: CompletionContext,
        prefix: &str,
    ) -> Vec<CompletionItem> {
        let keywords = Self::keywords_for_context(dialect, context);
        let prefix_upper = prefix.to_uppercase();

        keywords
            .iter()
            .filter(|kw| prefix.is_empty() || kw.starts_with(&prefix_upper))
            .map(|kw| CompletionItem {
                label: kw.to_string(),
                kind: Some(CompletionItemKind::KEYWORD),
                detail: Some(format!("{} keyword", dialect.name())),
                insert_text: Some(kw.to_string()),
                insert_text_format: Some(InsertTextFormat::PLAIN_TEXT),
                ..Default::default()
            })
            .collect()
    }

    fn keywords_for_context(dialect: DialectType, context: CompletionContext) -> Vec<&'static str> {
        match context {
            CompletionContext::Start => vec![
                "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "WITH",
                "EXPLAIN", "ANALYZE",
            ],
            CompletionContext::AfterSelect => {
                vec!["DISTINCT", "ALL", "*", "AS", "FROM", "CASE", "WHEN", "CAST"]
            }
            CompletionContext::AfterFrom => vec![
                "WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "ON", "AS", "GROUP",
                "ORDER", "LIMIT", "OFFSET", "UNION",
            ],
            CompletionContext::AfterWhere => vec![
                "AND", "OR", "NOT", "IN", "EXISTS", "BETWEEN", "LIKE", "IS", "NULL", "TRUE",
                "FALSE", "CASE",
            ],
            CompletionContext::AfterJoin => vec!["ON", "USING", "AS"],
            CompletionContext::AfterOn => vec!["AND", "OR", "WHERE", "GROUP", "ORDER"],
            CompletionContext::AfterGroupBy => vec!["HAVING", "ORDER", "LIMIT"],
            CompletionContext::AfterOrderBy => {
                vec!["ASC", "DESC", "NULLS", "FIRST", "LAST", "LIMIT"]
            }
            CompletionContext::AfterInsertInto => vec!["VALUES", "SELECT", "DEFAULT"],
            CompletionContext::AfterUpdate => vec!["SET", "WHERE"],
            CompletionContext::AfterSet => vec!["WHERE"],
            CompletionContext::AfterCreate => vec![
                "TABLE",
                "VIEW",
                "INDEX",
                "SCHEMA",
                "DATABASE",
                "FUNCTION",
                "PROCEDURE",
                "TRIGGER",
                "SEQUENCE",
                "TYPE",
            ],
            CompletionContext::AfterDrop => vec![
                "TABLE",
                "VIEW",
                "INDEX",
                "SCHEMA",
                "DATABASE",
                "FUNCTION",
                "PROCEDURE",
                "TRIGGER",
                "SEQUENCE",
                "TYPE",
                "IF",
                "EXISTS",
            ],
            CompletionContext::AfterAlter => vec!["TABLE", "VIEW", "INDEX", "SCHEMA", "DATABASE"],
            CompletionContext::Unknown => dialect.keywords().to_vec(),
        }
    }

    fn function_completions(dialect: DialectType, prefix: &str) -> Vec<CompletionItem> {
        let functions = dialect.builtin_functions();
        let prefix_upper = prefix.to_uppercase();

        functions
            .iter()
            .filter(|f| prefix.is_empty() || f.starts_with(&prefix_upper))
            .map(|f| {
                let snippet = format!("{}($0)", f);
                CompletionItem {
                    label: f.to_string(),
                    kind: Some(CompletionItemKind::FUNCTION),
                    label_details: Some(CompletionItemLabelDetails {
                        detail: Some("()".to_string()),
                        description: Some(format!("{} function", dialect.name())),
                    }),
                    insert_text: Some(snippet),
                    insert_text_format: Some(InsertTextFormat::SNIPPET),
                    documentation: Some(Documentation::MarkupContent(MarkupContent {
                        kind: MarkupKind::Markdown,
                        value: format!("**{}** - {} built-in function", f, dialect.name()),
                    })),
                    ..Default::default()
                }
            })
            .collect()
    }

    fn table_completions(tables: &[TableInfo], prefix: &str) -> Vec<CompletionItem> {
        let prefix_upper = prefix.to_uppercase();

        tables
            .iter()
            .filter(|t| prefix.is_empty() || t.name.to_uppercase().starts_with(&prefix_upper))
            .map(|t| {
                let detail = match &t.schema {
                    Some(s) => format!("{}.{}", s, t.name),
                    None => t.name.clone(),
                };
                let doc = t.comment.as_ref().map(|c: &String| {
                    Documentation::MarkupContent(MarkupContent {
                        kind: MarkupKind::PlainText,
                        value: c.clone(),
                    })
                });
                CompletionItem {
                    label: t.name.clone(),
                    kind: Some(CompletionItemKind::CLASS),
                    detail: Some(detail),
                    documentation: doc,
                    ..Default::default()
                }
            })
            .collect()
    }

    fn column_completions(
        columns: &[ColumnInfo],
        prefix: &str,
        table_name: Option<&str>,
    ) -> Vec<CompletionItem> {
        let prefix_upper = prefix.to_uppercase();

        columns
            .iter()
            .filter(|c| prefix.is_empty() || c.name.to_uppercase().starts_with(&prefix_upper))
            .map(|c: &ColumnInfo| {
                let detail = c.display_type();
                let description = table_name.map(|t| format!("from {}", t));
                let doc = c.comment.as_ref().map(|comment: &String| {
                    Documentation::MarkupContent(MarkupContent {
                        kind: MarkupKind::PlainText,
                        value: comment.clone(),
                    })
                });
                CompletionItem {
                    label: c.name.clone(),
                    kind: Some(CompletionItemKind::FIELD),
                    detail: Some(detail),
                    label_details: description.map(|d| CompletionItemLabelDetails {
                        detail: None,
                        description: Some(d),
                    }),
                    documentation: doc,
                    sort_text: Some(format!("{:04}", c.ordinal_position)),
                    ..Default::default()
                }
            })
            .collect()
    }

    fn get_table_alias_before_dot(text: &str, offset: usize) -> Option<String> {
        let text_before = &text[..offset.min(text.len())];
        let chars: Vec<char> = text_before.chars().collect();

        if chars.is_empty() {
            return None;
        }

        let last_char_idx = chars.len() - 1;
        if chars[last_char_idx] != '.' {
            let mut i = last_char_idx;
            while i > 0 && (chars[i].is_alphanumeric() || chars[i] == '_') {
                i -= 1;
            }
            if chars[i] != '.' {
                return None;
            }
        }

        let dot_idx = chars.iter().rposition(|&c| c == '.')?;
        if dot_idx == 0 {
            return None;
        }

        let end;
        let mut start = dot_idx - 1;

        while start > 0 && chars[start].is_whitespace() {
            start -= 1;
        }
        end = start + 1;

        while start > 0 && (chars[start - 1].is_alphanumeric() || chars[start - 1] == '_') {
            start -= 1;
        }

        if start == end {
            return None;
        }

        Some(chars[start..end].iter().collect())
    }

    pub fn find_tables_in_query(text: &str) -> Vec<String> {
        let cleaned = Self::strip_sql_comments_and_strings(text);
        let upper = cleaned.to_ascii_uppercase();
        let mut tables = Vec::new();

        let patterns = ["FROM ", "JOIN ", "UPDATE ", "INTO "];
        for pattern in patterns {
            let mut search_start = 0;
            while let Some(pos) = upper[search_start..].find(pattern) {
                let start = search_start + pos + pattern.len();
                let remaining = &cleaned[start..];

                let table_name: String = remaining
                    .chars()
                    .take_while(|c| c.is_alphanumeric() || *c == '_' || *c == '.')
                    .collect();

                if !table_name.is_empty() {
                    let name = table_name.split('.').last().unwrap_or(&table_name);
                    tables.push(name.to_string());
                }

                search_start = start;
            }
        }

        tables
    }

    pub fn find_table_aliases(text: &str) -> std::collections::HashMap<String, String> {
        let cleaned = Self::strip_sql_comments_and_strings(text);
        let upper = cleaned.to_ascii_uppercase();
        let mut aliases = std::collections::HashMap::new();
        let clause_keywords = [
            "ON", "WHERE", "SET", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS",
            "OUTER", "NATURAL", "LATERAL", "USING", "GROUP", "ORDER", "HAVING", "LIMIT",
            "OFFSET", "FETCH", "UNION", "INTERSECT", "EXCEPT", "VALUES", "SELECT", "FROM",
            "INTO", "UPDATE", "DELETE", "AND", "OR", "AS",
        ];

        let patterns = ["FROM ", "JOIN ", "UPDATE ", "INTO "];
        for pattern in patterns {
            let mut search_start = 0;
            while let Some(pos) = upper[search_start..].find(pattern) {
                let start = search_start + pos + pattern.len();
                let remaining = &cleaned[start..];
                let trimmed = remaining.trim_start();
                let table_token: String = trimmed
                    .chars()
                    .take_while(|c| c.is_alphanumeric() || *c == '_' || *c == '.' || *c == '"' || *c == '`')
                    .collect();

                if !table_token.is_empty() {
                    let clean_table = table_token
                        .split('.')
                        .last()
                        .unwrap_or(&table_token)
                        .trim_matches(|c| c == '"' || c == '`');
                    if !clean_table.is_empty() {
                        let after_table = trimmed[table_token.len()..].trim_start();
                        let after_as = if after_table
                            .get(..2)
                            .is_some_and(|s| s.eq_ignore_ascii_case("AS"))
                            && after_table
                                .as_bytes()
                                .get(2)
                                .is_some_and(|b| b.is_ascii_whitespace())
                        {
                            after_table[2..].trim_start()
                        } else {
                            after_table
                        };
                        let alias_token: String = after_as
                            .chars()
                            .take_while(|c| c.is_alphanumeric() || *c == '_' || *c == '"' || *c == '`')
                            .collect();
                        let clean_alias = alias_token.trim_matches(|c| c == '"' || c == '`');
                        if !clean_alias.is_empty()
                            && !clause_keywords.iter().any(|kw| clean_alias.eq_ignore_ascii_case(kw))
                        {
                            aliases.insert(clean_alias.to_lowercase(), clean_table.to_string());
                        }
                    }
                }

                search_start = start;
            }
        }
        aliases
    }

    pub fn resolve_table_alias_in_query<'a>(
        alias: &str,
        text: &str,
        schema_tables: &'a [TableInfo],
    ) -> Option<&'a TableInfo> {
        let aliases = Self::find_table_aliases(text);
        if let Some(real_table) = aliases.get(&alias.to_lowercase()) {
            if let Some(found) = schema_tables
                .iter()
                .find(|t| t.name.eq_ignore_ascii_case(real_table))
            {
                return Some(found);
            }
        }
        let referenced = Self::find_tables_in_query(text);
        Self::resolve_table_alias(alias, &referenced, schema_tables)
    }

    pub fn resolve_table_alias<'a>(
        alias: &str,
        referenced_tables: &[String],
        schema_tables: &'a [TableInfo],
    ) -> Option<&'a TableInfo> {
        for table_ref in referenced_tables {
            if table_ref.eq_ignore_ascii_case(alias) {
                return schema_tables
                    .iter()
                    .find(|t| t.name.eq_ignore_ascii_case(table_ref));
            }
        }

        schema_tables
            .iter()
            .find(|t| t.name.eq_ignore_ascii_case(alias))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_context_detection_start() {
        let context = CompletionProvider::determine_context("", 0);
        assert_eq!(context, CompletionContext::Start);
    }

    #[test]
    fn test_context_detection_after_select() {
        let context = CompletionProvider::determine_context("SELECT ", 7);
        assert_eq!(context, CompletionContext::AfterSelect);
    }

    #[test]
    fn test_context_detection_after_from() {
        let context = CompletionProvider::determine_context("SELECT * FROM ", 14);
        assert_eq!(context, CompletionContext::AfterFrom);
    }

    #[test]
    fn test_context_detection_after_where() {
        let context = CompletionProvider::determine_context("SELECT * FROM users WHERE ", 26);
        assert_eq!(context, CompletionContext::AfterWhere);
    }

    #[test]
    fn test_word_prefix() {
        let prefix = CompletionProvider::get_word_prefix("SELECT * FROM us", 16);
        assert_eq!(prefix, "us");

        let prefix = CompletionProvider::get_word_prefix("SELECT ", 7);
        assert_eq!(prefix, "");
    }

    #[test]
    fn test_keyword_completions() {
        let items = CompletionProvider::get_completions("SEL", 3, DialectType::PostgreSql);
        assert!(items.iter().any(|i| i.label == "SELECT"));
    }

    #[test]
    fn test_function_completions() {
        let items = CompletionProvider::get_completions("SELECT COU", 10, DialectType::PostgreSql);
        assert!(items.iter().any(|i| i.label == "COUNT"));
    }

    fn make_test_schema() -> SchemaContext {
        use crate::schema::types::TableType;

        SchemaContext {
            tables: vec![
                TableInfo {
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
                            comment: Some("Primary key".to_string()),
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
                        ColumnInfo {
                            name: "email".to_string(),
                            data_type: "VARCHAR(255)".to_string(),
                            nullable: false,
                            ordinal_position: 3,
                            default_value: None,
                            is_primary_key: false,
                            is_foreign_key: false,
                            comment: None,
                        },
                    ],
                    comment: Some("User accounts".to_string()),
                },
                TableInfo {
                    name: "orders".to_string(),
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
                            name: "user_id".to_string(),
                            data_type: "INTEGER".to_string(),
                            nullable: false,
                            ordinal_position: 2,
                            default_value: None,
                            is_primary_key: false,
                            is_foreign_key: true,
                            comment: None,
                        },
                        ColumnInfo {
                            name: "total".to_string(),
                            data_type: "DECIMAL(10,2)".to_string(),
                            nullable: false,
                            ordinal_position: 3,
                            default_value: Some("0.00".to_string()),
                            is_primary_key: false,
                            is_foreign_key: false,
                            comment: None,
                        },
                    ],
                    comment: None,
                },
            ],
        }
    }

    #[test]
    fn test_table_completions_after_from() {
        let schema = make_test_schema();
        let items = CompletionProvider::get_completions_with_schema(
            "SELECT * FROM ",
            14,
            DialectType::PostgreSql,
            Some(&schema),
        );

        assert!(items.iter().any(|i| i.label == "users"));
        assert!(items.iter().any(|i| i.label == "orders"));
    }

    #[test]
    fn test_table_completions_with_prefix() {
        let schema = make_test_schema();
        let items = CompletionProvider::get_completions_with_schema(
            "SELECT * FROM us",
            16,
            DialectType::PostgreSql,
            Some(&schema),
        );

        assert!(items.iter().any(|i| i.label == "users"));
        assert!(!items.iter().any(|i| i.label == "orders"));
    }

    #[test]
    fn test_column_completions_after_select() {
        let schema = make_test_schema();
        let items = CompletionProvider::get_completions_with_schema(
            "SELECT  FROM users",
            7,
            DialectType::PostgreSql,
            Some(&schema),
        );

        assert!(items.iter().any(|i| i.label == "id"));
        assert!(items.iter().any(|i| i.label == "name"));
        assert!(items.iter().any(|i| i.label == "email"));
    }

    #[test]
    fn test_column_completions_with_table_dot() {
        let schema = make_test_schema();
        let items = CompletionProvider::get_completions_with_schema(
            "SELECT users. FROM users",
            13,
            DialectType::PostgreSql,
            Some(&schema),
        );

        assert!(items.iter().any(|i| i.label == "id"));
        assert!(items.iter().any(|i| i.label == "name"));
    }

    #[test]
    fn test_find_tables_in_query() {
        let tables = CompletionProvider::find_tables_in_query(
            "SELECT * FROM users JOIN orders ON users.id = orders.user_id",
        );
        assert!(tables.contains(&"users".to_string()));
        assert!(tables.contains(&"orders".to_string()));

        // Unicode char whose uppercasing changes UTF-8 byte length ('ȿ' 2B -> 'Ȿ' 3B)
        let uni = CompletionProvider::find_tables_in_query("SELECT 'ȿ' FROM 가");
        assert_eq!(uni, vec!["가".to_string()]);

        // Explicit and implicit SQL table alias resolution
        let aliases = CompletionProvider::find_table_aliases(
            "SELECT u.id, o.total FROM users AS u JOIN orders o ON u.id = o.user_id",
        );
        assert_eq!(aliases.get("u").map(String::as_str), Some("users"));
        assert_eq!(aliases.get("o").map(String::as_str), Some("orders"));

        // Non-ASCII multi-byte alias must not panic on UTF-8 boundary
        let ko_aliases = CompletionProvider::find_table_aliases("SELECT 가.id FROM users 가");
        assert_eq!(ko_aliases.get("가").map(String::as_str), Some("users"));
    }

    #[test]
    fn test_get_table_alias_before_dot() {
        let alias = CompletionProvider::get_table_alias_before_dot("SELECT u.", 9);
        assert_eq!(alias, Some("u".to_string()));

        let alias = CompletionProvider::get_table_alias_before_dot("SELECT users.", 13);
        assert_eq!(alias, Some("users".to_string()));

        let alias = CompletionProvider::get_table_alias_before_dot("SELECT ", 7);
        assert_eq!(alias, None);
    }

    #[test]
    fn test_comments_and_strings_ignored_in_aliases_and_context() {
        let schema = make_test_schema();
        let sql = "SELECT u.\nFROM users u\n/* FROM orders u */\n-- FROM orders u\n";
        let items = CompletionProvider::get_completions_with_schema(
            sql,
            9,
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(items.iter().any(|i| i.label == "email"));
        assert!(!items.iter().any(|i| i.label == "total"));

        let ctx_sql = "SELECT /* FROM orders */ ";
        assert_eq!(
            CompletionProvider::determine_context(ctx_sql, ctx_sql.len()),
            CompletionContext::AfterSelect
        );

        let multi = "SELECT u.id FROM users u;\nSELECT u.id FROM orders u;";
        let stmt1 = CompletionProvider::current_statement_slice(multi, 9);
        let stmt2 = CompletionProvider::current_statement_slice(multi, 35);
        assert_eq!(
            CompletionProvider::resolve_table_alias_in_query("u", stmt1, &schema.tables)
                .map(|t| t.name.as_str()),
            Some("users")
        );
        assert_eq!(
            CompletionProvider::resolve_table_alias_in_query("u", stmt2, &schema.tables)
                .map(|t| t.name.as_str()),
            Some("orders")
        );
    }
}
