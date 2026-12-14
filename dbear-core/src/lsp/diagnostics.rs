#![allow(dead_code)]
use sqlparser::ast::{Expr, ObjectName, SelectItem, SetExpr, Statement, TableFactor};

use sqlparser::parser::Parser;
use tower_lsp::lsp_types::{Diagnostic, DiagnosticSeverity, Position, Range};

use super::completion::SchemaContext;
use super::dialect::DialectType;

pub struct DiagnosticsProvider;

impl DiagnosticsProvider {
    pub fn analyze(text: &str, dialect: DialectType) -> Vec<Diagnostic> {
        Self::analyze_with_schema(text, dialect, None)
    }

    pub fn analyze_with_schema(
        text: &str,
        dialect: DialectType,
        schema: Option<&SchemaContext>,
    ) -> Vec<Diagnostic> {
        let sql_dialect = dialect.create_dialect();

        match Parser::parse_sql(&*sql_dialect, text) {
            Ok(statements) => {
                if let Some(schema_ctx) = schema {
                    Self::semantic_validation(&statements, schema_ctx, text)
                } else {
                    Vec::new()
                }
            }
            Err(e) => {
                let (line, column, raw_message) = Self::parse_error_location(&e.to_string(), text);
                let (severity, message) = if let Some(hint) = dialect.dialect_specific_syntax_hint(text) {
                    (
                        DiagnosticSeverity::HINT,
                        format!("Dialect extension detected ({}); skipping strict generic parse error", hint),
                    )
                } else {
                    (DiagnosticSeverity::ERROR, raw_message)
                };

                vec![Diagnostic {
                    range: Range {
                        start: Position {
                            line,
                            character: column,
                        },
                        end: Position {
                            line,
                            character: column + 1,
                        },
                    },
                    severity: Some(severity),
                    code: None,
                    code_description: None,
                    source: Some("dbear-sql".to_string()),
                    message,
                    related_information: None,
                    tags: None,
                    data: None,
                }]
            }
        }
    }

    fn semantic_validation(
        statements: &[Statement],
        schema: &SchemaContext,
        text: &str,
    ) -> Vec<Diagnostic> {
        let mut diagnostics = Vec::new();

        for stmt in statements {
            Self::validate_statement(stmt, schema, text, &mut diagnostics);
        }

        diagnostics
    }

    fn validate_statement(
        stmt: &Statement,
        schema: &SchemaContext,
        text: &str,
        diagnostics: &mut Vec<Diagnostic>,
    ) {
        match stmt {
            Statement::Query(query) => {
                Self::validate_query_body(&query.body, schema, text, diagnostics);
            }
            Statement::Insert(insert) => {
                Self::validate_table_name(&insert.table_name, schema, text, diagnostics);
            }
            Statement::Update { table, .. } => {
                if let TableFactor::Table { name, .. } = &table.relation {
                    Self::validate_table_name(name, schema, text, diagnostics);
                }
            }
            Statement::Delete(delete) => match &delete.from {
                sqlparser::ast::FromTable::WithFromKeyword(tables) => {
                    for table in tables {
                        if let TableFactor::Table { name, .. } = &table.relation {
                            Self::validate_table_name(name, schema, text, diagnostics);
                        }
                    }
                }
                sqlparser::ast::FromTable::WithoutKeyword(tables) => {
                    for table in tables {
                        if let TableFactor::Table { name, .. } = &table.relation {
                            Self::validate_table_name(name, schema, text, diagnostics);
                        }
                    }
                }
            },
            _ => {}
        }
    }

    fn validate_query_body(
        body: &SetExpr,
        schema: &SchemaContext,
        text: &str,
        diagnostics: &mut Vec<Diagnostic>,
    ) {
        match body {
            SetExpr::Select(select) => {
                let mut alias_map: std::collections::HashMap<String, String> =
                    std::collections::HashMap::new();

                for table in &select.from {
                    Self::collect_tables_from_factor(&table.relation, &mut alias_map);
                    for join in &table.joins {
                        Self::collect_tables_from_factor(&join.relation, &mut alias_map);
                    }
                }

                for table_name in alias_map.values() {
                    if !schema
                        .tables
                        .iter()
                        .any(|t| t.name.eq_ignore_ascii_case(table_name))
                    {
                        if let Some((line, col)) = Self::find_identifier_position(text, table_name)
                        {
                            diagnostics.push(Self::create_warning(
                                line,
                                col,
                                table_name.encode_utf16().count() as u32,
                                format!("Table '{}' not found in schema", table_name),
                            ));
                        }
                    }
                }

                for item in &select.projection {
                    Self::validate_select_item(item, &alias_map, schema, text, diagnostics);
                }

                if let Some(selection) = &select.selection {
                    Self::validate_expression(selection, &alias_map, schema, text, diagnostics);
                }
            }
            SetExpr::SetOperation { left, right, .. } => {
                Self::validate_query_body(left, schema, text, diagnostics);
                Self::validate_query_body(right, schema, text, diagnostics);
            }
            _ => {}
        }
    }

    fn collect_tables_from_factor(
        factor: &TableFactor,
        alias_map: &mut std::collections::HashMap<String, String>,
    ) {
        match factor {
            TableFactor::Table { name, alias, .. } => {
                let table_name = name.0.last().map(|i| i.value.clone()).unwrap_or_default();
                if let Some(a) = alias {
                    alias_map.insert(a.name.value.to_lowercase(), table_name.clone());
                }
                alias_map.insert(table_name.to_lowercase(), table_name);
            }
            TableFactor::Derived {
                alias, subquery, ..
            } => {
                if let Some(a) = alias {
                    alias_map.insert(a.name.value.to_lowercase(), format!("(subquery)"));
                }
                Self::validate_query_body_for_aliases(&subquery.body, alias_map);
            }
            TableFactor::NestedJoin {
                table_with_joins, ..
            } => {
                Self::collect_tables_from_factor(&table_with_joins.relation, alias_map);
                for join in &table_with_joins.joins {
                    Self::collect_tables_from_factor(&join.relation, alias_map);
                }
            }
            _ => {}
        }
    }

    fn validate_query_body_for_aliases(
        body: &SetExpr,
        alias_map: &mut std::collections::HashMap<String, String>,
    ) {
        if let SetExpr::Select(select) = body {
            for table in &select.from {
                Self::collect_tables_from_factor(&table.relation, alias_map);
            }
        }
    }

    fn validate_table_name(
        name: &ObjectName,
        schema: &SchemaContext,
        text: &str,
        diagnostics: &mut Vec<Diagnostic>,
    ) {
        let table_name = name.0.last().map(|i| i.value.clone()).unwrap_or_default();
        if !schema
            .tables
            .iter()
            .any(|t| t.name.eq_ignore_ascii_case(&table_name))
        {
            if let Some((line, col)) = Self::find_identifier_position(text, &table_name) {
                diagnostics.push(Self::create_warning(
                    line,
                    col,
                    table_name.encode_utf16().count() as u32,
                    format!("Table '{}' not found in schema", table_name),
                ));
            }
        }
    }

    fn validate_select_item(
        item: &SelectItem,
        alias_map: &std::collections::HashMap<String, String>,
        schema: &SchemaContext,
        text: &str,
        diagnostics: &mut Vec<Diagnostic>,
    ) {
        match item {
            SelectItem::UnnamedExpr(expr) | SelectItem::ExprWithAlias { expr, .. } => {
                Self::validate_expression(expr, alias_map, schema, text, diagnostics);
            }
            SelectItem::QualifiedWildcard(name, _) => {
                let table_ref = name.0.last().map(|i| i.value.clone()).unwrap_or_default();
                if !alias_map.contains_key(&table_ref.to_lowercase()) {
                    if let Some((line, col)) = Self::find_identifier_position(text, &table_ref) {
                        diagnostics.push(Self::create_warning(
                            line,
                            col,
                            table_ref.encode_utf16().count() as u32,
                            format!("Table or alias '{}' not found in FROM clause", table_ref),
                        ));
                    }
                }
            }
            _ => {}
        }
    }

    fn validate_expression(
        expr: &Expr,
        alias_map: &std::collections::HashMap<String, String>,
        schema: &SchemaContext,
        text: &str,
        diagnostics: &mut Vec<Diagnostic>,
    ) {
        match expr {
            Expr::CompoundIdentifier(parts) if parts.len() == 2 => {
                let table_ref = &parts[0].value;
                let column_name = &parts[1].value;

                if let Some(table) = Self::resolve_table_ref(table_ref, alias_map, schema) {
                    if !table
                        .columns
                        .iter()
                        .any(|c| c.name.eq_ignore_ascii_case(column_name))
                        && !table.columns.is_empty()
                    {
                        if let Some((line, col)) = Self::find_identifier_position(text, column_name)
                        {
                            diagnostics.push(Self::create_warning(
                                line,
                                col,
                                column_name.encode_utf16().count() as u32,
                                format!(
                                    "Column '{}' not found in table '{}'",
                                    column_name, table.name
                                ),
                            ));
                        }
                    }
                }
            }
            Expr::BinaryOp { left, right, .. } => {
                Self::validate_expression(left, alias_map, schema, text, diagnostics);
                Self::validate_expression(right, alias_map, schema, text, diagnostics);
            }
            Expr::Function(func) => {
                if let sqlparser::ast::FunctionArguments::List(arg_list) = &func.args {
                    for arg in &arg_list.args {
                        if let sqlparser::ast::FunctionArg::Unnamed(
                            sqlparser::ast::FunctionArgExpr::Expr(e),
                        ) = arg
                        {
                            Self::validate_expression(e, alias_map, schema, text, diagnostics);
                        }
                    }
                }
            }
            Expr::Nested(inner) => {
                Self::validate_expression(inner, alias_map, schema, text, diagnostics);
            }
            Expr::InList { expr, list, .. } => {
                Self::validate_expression(expr, alias_map, schema, text, diagnostics);
                for item in list {
                    Self::validate_expression(item, alias_map, schema, text, diagnostics);
                }
            }
            Expr::Between {
                expr, low, high, ..
            } => {
                Self::validate_expression(expr, alias_map, schema, text, diagnostics);
                Self::validate_expression(low, alias_map, schema, text, diagnostics);
                Self::validate_expression(high, alias_map, schema, text, diagnostics);
            }
            Expr::Case {
                operand,
                conditions,
                results,
                else_result,
            } => {
                if let Some(op) = operand {
                    Self::validate_expression(op, alias_map, schema, text, diagnostics);
                }
                for cond in conditions {
                    Self::validate_expression(cond, alias_map, schema, text, diagnostics);
                }
                for res in results {
                    Self::validate_expression(res, alias_map, schema, text, diagnostics);
                }
                if let Some(else_res) = else_result {
                    Self::validate_expression(else_res, alias_map, schema, text, diagnostics);
                }
            }
            _ => {}
        }
    }

    fn resolve_table_ref<'a>(
        table_ref: &str,
        alias_map: &std::collections::HashMap<String, String>,
        schema: &'a SchemaContext,
    ) -> Option<&'a crate::schema::types::TableInfo> {
        if let Some(actual_table) = alias_map.get(&table_ref.to_lowercase()) {
            return schema
                .tables
                .iter()
                .find(|t| t.name.eq_ignore_ascii_case(actual_table));
        }
        schema
            .tables
            .iter()
            .find(|t| t.name.eq_ignore_ascii_case(table_ref))
    }

    fn find_identifier_position(text: &str, identifier: &str) -> Option<(u32, u32)> {
        if identifier.is_empty() {
            return None;
        }
        let id_upper = identifier.to_ascii_uppercase();
        for (line_num, line) in text.lines().enumerate() {
            let line_upper = line.to_ascii_uppercase();
            for (byte_pos, _) in line_upper.match_indices(&id_upper) {
                let before_ok = byte_pos == 0
                    || !line[..byte_pos]
                        .chars()
                        .next_back()
                        .unwrap_or(' ')
                        .is_alphanumeric();
                let after_byte = byte_pos + id_upper.len();
                let after_ok = after_byte >= line.len()
                    || !line[after_byte..]
                        .chars()
                        .next()
                        .unwrap_or(' ')
                        .is_alphanumeric();

                if before_ok && after_ok {
                    let utf16_col = line[..byte_pos].encode_utf16().count() as u32;
                    return Some((line_num as u32, utf16_col));
                }
            }
        }
        None
    }

    fn create_warning(line: u32, col: u32, len: u32, message: String) -> Diagnostic {
        Diagnostic {
            range: Range {
                start: Position {
                    line,
                    character: col,
                },
                end: Position {
                    line,
                    character: col + len,
                },
            },
            severity: Some(DiagnosticSeverity::WARNING),
            code: None,
            code_description: None,
            source: Some("dbear-semantic".to_string()),
            message,
            related_information: None,
            tags: None,
            data: None,
        }
    }

    fn parse_error_location(error_msg: &str, text: &str) -> (u32, u32, String) {
        let friendly_message = Self::make_friendly_error_message(error_msg, text);

        if let Some(pos) = Self::extract_position_from_error(error_msg) {
            return (pos.0, pos.1, friendly_message);
        }

        if let Some(token) = Self::extract_token_from_error(error_msg) {
            if let Some((line, col)) = Self::find_token_position(text, &token) {
                return (line, col, friendly_message);
            }
        }

        (0, 0, friendly_message)
    }

    fn make_friendly_error_message(error_msg: &str, text: &str) -> String {
        let error_lower = error_msg.to_lowercase();
        let text_upper = text.to_uppercase();

        if error_lower.contains("expected") && error_lower.contains("found") {
            if let Some(friendly) = Self::detect_dialect_specific_syntax(&text_upper, error_msg) {
                return friendly;
            }
        }

        if error_lower.contains("connect by") || text_upper.contains("CONNECT BY") {
            return format!(
                "Oracle hierarchical query syntax (CONNECT BY) is not supported by the SQL parser. \
                 The query may still execute correctly on Oracle databases. Original error: {}",
                error_msg
            );
        }

        if error_lower.contains("start with") && text_upper.contains("START WITH") {
            return format!(
                "Oracle hierarchical query syntax (START WITH) is not supported by the SQL parser. \
                 The query may still execute correctly on Oracle databases. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("FETCH FIRST") && error_lower.contains("fetch") {
            return format!(
                "FETCH FIRST clause may not be fully supported for this dialect. \
                 Try using LIMIT instead, or the query may still work on the target database. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("WITH UR")
            || text_upper.contains("WITH RR")
            || text_upper.contains("WITH CS")
        {
            return format!(
                "DB2 isolation level clause (WITH UR/RR/CS/RS) is not supported by the SQL parser. \
                 The query may still execute correctly on DB2 databases. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("FOR UPDATE OF") {
            return format!(
                "FOR UPDATE OF clause may not be fully supported. \
                 The query may still execute correctly on the target database. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("PIVOT") || text_upper.contains("UNPIVOT") {
            return format!(
                "PIVOT/UNPIVOT syntax is database-specific and may not be fully supported by the parser. \
                 The query may still execute correctly on Oracle/SQL Server. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("MODEL") && text_upper.contains("DIMENSION BY") {
            return format!(
                "Oracle MODEL clause is not supported by the SQL parser. \
                 The query may still execute correctly on Oracle databases. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("MATCH_RECOGNIZE") {
            return format!(
                "MATCH_RECOGNIZE pattern matching is not supported by the SQL parser. \
                 The query may still execute correctly on Oracle/Snowflake. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("XMLTABLE") || text_upper.contains("XMLQUERY") {
            return format!(
                "XML functions (XMLTABLE, XMLQUERY) may not be fully supported by the parser. \
                 The query may still execute correctly on the target database. Original error: {}",
                error_msg
            );
        }

        if text_upper.contains("JSON_TABLE") {
            return format!(
                "JSON_TABLE function may not be fully supported by the parser. \
                 The query may still execute correctly on the target database. Original error: {}",
                error_msg
            );
        }

        if error_lower.contains("expected") {
            if let Some(expected) = Self::extract_expected_from_error(error_msg) {
                return format!(
                    "Syntax error: expected {}. Check for missing keywords, parentheses, or commas.",
                    expected
                );
            }
        }

        error_msg.to_string()
    }

    fn detect_dialect_specific_syntax(text_upper: &str, error_msg: &str) -> Option<String> {
        let oracle_keywords = [
            ("ROWNUM", "Oracle ROWNUM pseudo-column"),
            ("ROWID", "Oracle ROWID pseudo-column"),
            ("SYSDATE", "Oracle SYSDATE function"),
            ("SYSTIMESTAMP", "Oracle SYSTIMESTAMP function"),
            ("NVL2", "Oracle NVL2 function"),
            ("DECODE", "Oracle DECODE function"),
            ("LISTAGG", "Oracle LISTAGG function"),
        ];

        for (keyword, desc) in oracle_keywords {
            if text_upper.contains(keyword)
                && error_msg.to_lowercase().contains(&keyword.to_lowercase())
            {
                return Some(format!(
                    "{} may not be recognized by the SQL parser but will work on Oracle databases. Original error: {}",
                    desc, error_msg
                ));
            }
        }

        let db2_keywords = [
            ("CURRENT DATE", "DB2 special register CURRENT DATE"),
            ("CURRENT TIME", "DB2 special register CURRENT TIME"),
            (
                "CURRENT TIMESTAMP",
                "DB2 special register CURRENT TIMESTAMP",
            ),
            ("CURRENT USER", "DB2 special register CURRENT USER"),
        ];

        for (keyword, desc) in db2_keywords {
            if text_upper.contains(keyword) {
                return Some(format!(
                    "{} may not be recognized by the SQL parser but will work on DB2 databases. Original error: {}",
                    desc, error_msg
                ));
            }
        }

        None
    }

    fn extract_expected_from_error(error_msg: &str) -> Option<String> {
        let patterns = [
            r"[Ee]xpected\s+(.+?),\s+found",
            r"[Ee]xpected\s+(.+?)$",
            r"[Ee]xpected\s+one\s+of\s+(.+?),\s+found",
        ];

        for pattern in patterns {
            if let Ok(re) = regex_lite::Regex::new(pattern) {
                if let Some(caps) = re.captures(error_msg) {
                    if let Some(expected) = caps.get(1) {
                        return Some(expected.as_str().to_string());
                    }
                }
            }
        }
        None
    }

    fn extract_position_from_error(error_msg: &str) -> Option<(u32, u32, String)> {
        let patterns = [
            r"at Line: (\d+), Column: (\d+)",
            r"line (\d+), column (\d+)",
            r"Line (\d+), Column (\d+)",
        ];

        for pattern in patterns {
            if let Ok(re) = regex_lite::Regex::new(pattern) {
                if let Some(caps) = re.captures(error_msg) {
                    if let (Some(line), Some(col)) = (caps.get(1), caps.get(2)) {
                        let line_num: u32 = line.as_str().parse().unwrap_or(1);
                        let col_num: u32 = col.as_str().parse().unwrap_or(1);
                        return Some((
                            line_num.saturating_sub(1),
                            col_num.saturating_sub(1),
                            error_msg.to_string(),
                        ));
                    }
                }
            }
        }
        None
    }

    fn extract_token_from_error(error_msg: &str) -> Option<String> {
        let patterns = [
            r#"found: (\w+)"#,
            r#"unexpected token[:\s]+(\w+)"#,
            r#"Expected .+, found (\w+)"#,
        ];

        for pattern in patterns {
            if let Ok(re) = regex_lite::Regex::new(pattern) {
                if let Some(caps) = re.captures(error_msg) {
                    if let Some(token) = caps.get(1) {
                        return Some(token.as_str().to_string());
                    }
                }
            }
        }
        None
    }

    fn find_token_position(text: &str, token: &str) -> Option<(u32, u32)> {
        for (line_num, line) in text.lines().enumerate() {
            if let Some(col) = line.to_uppercase().find(&token.to_uppercase()) {
                return Some((line_num as u32, col as u32));
            }
        }
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_valid_sql_no_diagnostics() {
        let diagnostics = DiagnosticsProvider::analyze(
            "SELECT * FROM users WHERE id = 1",
            DialectType::PostgreSql,
        );
        assert!(diagnostics.is_empty());
    }

    #[test]
    fn test_syntax_error_detected() {
        let diagnostics =
            DiagnosticsProvider::analyze("SELECT * FORM users", DialectType::PostgreSql);
        assert!(!diagnostics.is_empty());
        assert_eq!(diagnostics[0].severity, Some(DiagnosticSeverity::ERROR));
    }

    #[test]
    fn test_multiple_statements() {
        let diagnostics =
            DiagnosticsProvider::analyze("SELECT 1; SELECT 2; SELECT 3", DialectType::PostgreSql);
        assert!(diagnostics.is_empty());
    }

    #[test]
    fn test_dialect_specific_syntax() {
        let pg_sql = "DELETE FROM users WHERE id = 1 RETURNING id";
        assert!(DiagnosticsProvider::analyze(pg_sql, DialectType::PostgreSql).is_empty());

        let mysql_sql = "SELECT * FROM users LIMIT 10, 5";
        assert!(DiagnosticsProvider::analyze(mysql_sql, DialectType::MySql).is_empty());
    }

    fn make_test_schema() -> SchemaContext {
        use crate::schema::types::{ColumnInfo, TableInfo, TableType};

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
                    comment: None,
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
                    ],
                    comment: None,
                },
            ],
        }
    }

    #[test]
    fn test_semantic_valid_table() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "SELECT * FROM users",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(diagnostics.is_empty());
    }

    #[test]
    fn test_semantic_invalid_table() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "SELECT * FROM nonexistent",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert_eq!(diagnostics.len(), 1);
        assert_eq!(diagnostics[0].severity, Some(DiagnosticSeverity::WARNING));
        assert!(diagnostics[0].message.contains("nonexistent"));
        assert!(diagnostics[0].message.contains("not found"));
    }

    #[test]
    fn test_semantic_valid_column() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "SELECT users.id, users.name FROM users",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(diagnostics.is_empty());
    }

    #[test]
    fn test_semantic_invalid_column() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "SELECT users.nonexistent FROM users",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert_eq!(diagnostics.len(), 1);
        assert!(diagnostics[0].message.contains("nonexistent"));
        assert!(diagnostics[0].message.contains("not found"));
    }

    #[test]
    fn test_semantic_join_tables() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "SELECT u.id, o.user_id FROM users u JOIN orders o ON u.id = o.user_id",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(diagnostics.is_empty());
    }

    #[test]
    fn test_semantic_insert_table() {
        let schema = make_test_schema();
        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "INSERT INTO users (id, name) VALUES (1, 'test')",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(diagnostics.is_empty());

        let diagnostics = DiagnosticsProvider::analyze_with_schema(
            "INSERT INTO nonexistent (id) VALUES (1)",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert_eq!(diagnostics.len(), 1);

        // Multi-byte Korean identifier inside comment + UPDATE must not panic on UTF-8 boundary
        let kr_diags = DiagnosticsProvider::analyze_with_schema(
            "/* x가 */ UPDATE \"가\" SET id = 1",
            DialectType::PostgreSql,
            Some(&schema),
        );
        assert!(kr_diags.iter().any(|d| d.message.contains("가")));
        let kr_diag = kr_diags.iter().find(|d| d.message.contains("가")).unwrap();
        assert_eq!(kr_diag.range.end.character - kr_diag.range.start.character, 1);
    }

    #[test]
    fn test_friendly_error_oracle_connect_by() {
        let sql = "SELECT * FROM employees CONNECT BY PRIOR employee_id = manager_id";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        assert!(
            !diagnostics.is_empty(),
            "Expected parse error for CONNECT BY syntax"
        );
        let msg = &diagnostics[0].message;
        assert!(
            msg.contains("CONNECT BY") || msg.contains("hierarchical"),
            "Error message should mention CONNECT BY or hierarchical. Got: {}",
            msg
        );
        assert!(
            msg.contains("Oracle"),
            "Error message should mention Oracle. Got: {}",
            msg
        );
    }

    #[test]
    fn test_friendly_error_db2_with_ur() {
        let sql = "SELECT * FROM users WITH UR";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        assert!(
            !diagnostics.is_empty(),
            "Expected parse error for WITH UR syntax"
        );
        let msg = &diagnostics[0].message;
        assert!(
            msg.contains("DB2") || msg.contains("isolation"),
            "Error message should mention DB2 or isolation. Got: {}",
            msg
        );
    }

    #[test]
    fn test_friendly_error_pivot() {
        let sql = "SELECT * FROM sales PIVOT (SUM(amount) FOR quarter IN ('Q1', 'Q2'))";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        if !diagnostics.is_empty() {
            let msg = &diagnostics[0].message;
            assert!(
                msg.contains("PIVOT") || msg.contains("database-specific"),
                "Error message should mention PIVOT. Got: {}",
                msg
            );
        }
    }

    #[test]
    fn test_friendly_error_json_table() {
        let sql = "SELECT * FROM JSON_TABLE('{\"a\":1}', '$' COLUMNS(a INT PATH '$.a'))";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        if !diagnostics.is_empty() {
            let msg = &diagnostics[0].message;
            assert!(
                msg.contains("JSON_TABLE"),
                "Error message should mention JSON_TABLE. Got: {}",
                msg
            );
        }
    }

    #[test]
    fn test_friendly_error_xmltable() {
        let sql = "SELECT * FROM XMLTABLE('/root' PASSING xml_col COLUMNS id INT PATH '@id')";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        if !diagnostics.is_empty() {
            let msg = &diagnostics[0].message;
            assert!(
                msg.contains("XML") || msg.contains("XMLTABLE"),
                "Error message should mention XML. Got: {}",
                msg
            );
        }
    }

    #[test]
    fn test_friendly_error_for_update_of() {
        let sql = "SELECT * FROM users FOR UPDATE OF name";
        let diagnostics = DiagnosticsProvider::analyze(sql, DialectType::Generic);
        if !diagnostics.is_empty() {
            let msg = &diagnostics[0].message;
            assert!(
                msg.contains("FOR UPDATE"),
                "Error message should mention FOR UPDATE. Got: {}",
                msg
            );
        }
    }

    #[test]
    fn test_extract_expected_from_error() {
        let expected = DiagnosticsProvider::extract_expected_from_error(
            "Expected SELECT, INSERT, or UPDATE, found DELETE",
        );
        assert!(expected.is_some());
        assert!(expected.unwrap().contains("SELECT"));
    }

    #[test]
    fn test_make_friendly_error_message_preserves_original() {
        let original = "sql parser error: Expected end of statement, found: CONNECT";
        let sql = "SELECT * FROM t CONNECT BY x = y";
        let friendly = DiagnosticsProvider::make_friendly_error_message(original, sql);
        assert!(
            friendly.contains("Original error:"),
            "Friendly message should include original error. Got: {}",
            friendly
        );
    }

    #[test]
    fn test_dialect_extension_downgrades_to_hint() {
        let diags = DiagnosticsProvider::analyze(
            "SELECT * FROM emp START WITH mgr_id IS NULL CONNECT BY PRIOR id = mgr_id",
            DialectType::Oracle,
        );
        if !diags.is_empty() {
            assert_eq!(diags[0].severity, Some(DiagnosticSeverity::HINT));
            assert!(diags[0].message.contains("Oracle hierarchical query"));
        }
    }
}
