use tower_lsp::lsp_types::{
    CompletionItem, CompletionItemKind, CompletionItemLabelDetails, Documentation,
    InsertTextFormat, MarkupContent, MarkupKind,
};

use super::dialect::DialectType;

pub struct CompletionProvider;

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
        let context = Self::determine_context(text, offset);
        let prefix = Self::get_word_prefix(text, offset);

        let mut items = Vec::new();

        items.extend(Self::keyword_completions(dialect, context, &prefix));
        items.extend(Self::function_completions(dialect, &prefix));

        items
    }

    fn determine_context(text: &str, offset: usize) -> CompletionContext {
        let text_before = &text[..offset.min(text.len())];
        let upper = text_before.to_uppercase();
        let tokens: Vec<&str> = upper.split_whitespace().collect();

        if tokens.is_empty() {
            return CompletionContext::Start;
        }

        let last_significant = tokens
            .iter()
            .rev()
            .find(|t| !t.chars().all(|c| c.is_ascii_punctuation()))
            .copied()
            .unwrap_or("");

        match last_significant {
            "SELECT" | "DISTINCT" | "ALL" => CompletionContext::AfterSelect,
            "FROM" | "," if Self::is_after_from(&tokens) => CompletionContext::AfterFrom,
            "WHERE" | "AND" | "OR" => CompletionContext::AfterWhere,
            "JOIN" | "INNER" | "LEFT" | "RIGHT" | "FULL" | "CROSS" | "OUTER" => {
                CompletionContext::AfterJoin
            }
            "ON" => CompletionContext::AfterOn,
            "BY" if Self::is_after_group_by(&tokens) => CompletionContext::AfterGroupBy,
            "BY" if Self::is_after_order_by(&tokens) => CompletionContext::AfterOrderBy,
            "INTO" => CompletionContext::AfterInsertInto,
            "UPDATE" => CompletionContext::AfterUpdate,
            "SET" => CompletionContext::AfterSet,
            "CREATE" => CompletionContext::AfterCreate,
            "DROP" => CompletionContext::AfterDrop,
            "ALTER" => CompletionContext::AfterAlter,
            _ => CompletionContext::Unknown,
        }
    }

    fn is_after_from(tokens: &[&str]) -> bool {
        tokens.iter().any(|t| *t == "FROM")
    }

    fn is_after_group_by(tokens: &[&str]) -> bool {
        let mut found_group = false;
        for t in tokens.iter().rev() {
            if *t == "BY" && found_group {
                return true;
            }
            if *t == "GROUP" {
                found_group = true;
            }
        }
        false
    }

    fn is_after_order_by(tokens: &[&str]) -> bool {
        let mut found_order = false;
        for t in tokens.iter().rev() {
            if *t == "BY" && found_order {
                return true;
            }
            if *t == "ORDER" {
                found_order = true;
            }
        }
        false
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
}
