use sqlparser::parser::Parser;
use tower_lsp::lsp_types::{Diagnostic, DiagnosticSeverity, Position, Range};

use super::dialect::DialectType;

pub struct DiagnosticsProvider;

impl DiagnosticsProvider {
    pub fn analyze(text: &str, dialect: DialectType) -> Vec<Diagnostic> {
        let sql_dialect = dialect.create_dialect();

        match Parser::parse_sql(&*sql_dialect, text) {
            Ok(_) => Vec::new(),
            Err(e) => {
                let (line, column, message) = Self::parse_error_location(&e.to_string(), text);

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
                    severity: Some(DiagnosticSeverity::ERROR),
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

    fn parse_error_location(error_msg: &str, text: &str) -> (u32, u32, String) {
        if let Some(pos) = Self::extract_position_from_error(error_msg) {
            return pos;
        }

        if let Some(token) = Self::extract_token_from_error(error_msg) {
            if let Some((line, col)) = Self::find_token_position(text, &token) {
                return (line, col, error_msg.to_string());
            }
        }

        (0, 0, error_msg.to_string())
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
}
