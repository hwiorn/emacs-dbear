#![allow(dead_code)]

use sqlformat::{format, FormatOptions, Indent, QueryParams};

pub struct SqlFormatter;

impl SqlFormatter {
    pub fn new() -> Self {
        Self
    }

    pub fn format(sql: &str) -> String {
        let options = FormatOptions::default();
        format(sql, &QueryParams::None, &options)
    }

    pub fn format_with_options(sql: &str, indent_spaces: u8, uppercase: bool) -> String {
        let options = FormatOptions {
            indent: Indent::Spaces(indent_spaces),
            uppercase: Some(uppercase),
            lines_between_queries: 2,
            ignore_case_convert: None,
        };
        format(sql, &QueryParams::None, &options)
    }
}

impl Default for SqlFormatter {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_basic_formatting() {
        let sql = "select * from users where id = 1";
        let formatted = SqlFormatter::format(sql);

        assert!(formatted.contains("SELECT") || formatted.contains("select"));
        assert!(formatted.contains("FROM") || formatted.contains("from"));
    }

    #[test]
    fn test_multiline_formatting() {
        let sql = "select id, name, email from users where status = 'active' and created_at > '2024-01-01'";
        let formatted = SqlFormatter::format(sql);

        assert!(formatted.contains('\n'));
    }

    #[test]
    fn test_join_formatting() {
        let sql = "select u.id, o.total from users u join orders o on u.id = o.user_id where o.status = 'completed'";
        let formatted = SqlFormatter::format(sql);

        assert!(formatted.to_uppercase().contains("JOIN"));
        assert!(formatted.to_uppercase().contains("ON"));
    }

    #[test]
    fn test_insert_formatting() {
        let sql = "insert into users (id, name, email) values (1, 'John', 'john@example.com')";
        let formatted = SqlFormatter::format(sql);

        assert!(formatted.to_uppercase().contains("INSERT"));
        assert!(formatted.to_uppercase().contains("VALUES"));
    }

    #[test]
    fn test_update_formatting() {
        let sql = "update users set name = 'Jane', email = 'jane@example.com' where id = 1";
        let formatted = SqlFormatter::format(sql);

        assert!(formatted.to_uppercase().contains("UPDATE"));
        assert!(formatted.to_uppercase().contains("SET"));
    }

    #[test]
    fn test_empty_input() {
        let formatted = SqlFormatter::format("");
        assert!(formatted.is_empty());
    }

    #[test]
    fn test_uppercase_option() {
        let sql = "select * from users";
        let formatted = SqlFormatter::format_with_options(sql, 2, true);

        assert!(formatted.contains("SELECT"));
        assert!(formatted.contains("FROM"));
    }

    #[test]
    fn test_lowercase_option() {
        let sql = "SELECT * FROM users";
        let formatted = SqlFormatter::format_with_options(sql, 2, false);

        assert!(formatted.contains("select"));
        assert!(formatted.contains("from"));
    }
}
