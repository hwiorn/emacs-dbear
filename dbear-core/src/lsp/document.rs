#![allow(dead_code)]
use dashmap::DashMap;

use ropey::Rope;
use tower_lsp::lsp_types::Url;

use super::dialect::DialectType;

#[derive(Debug)]
pub struct Document {
    pub uri: Url,
    pub content: Rope,
    pub version: i32,
    pub driver_id: Option<String>,
    pub connection_id: Option<String>,
}

impl Document {
    pub fn new(uri: Url, content: String, version: i32) -> Self {
        Self {
            uri,
            content: Rope::from_str(&content),
            version,
            driver_id: None,
            connection_id: None,
        }
    }

    pub fn text(&self) -> String {
        self.content.to_string()
    }

    pub fn update(&mut self, content: String, version: i32) {
        self.content = Rope::from_str(&content);
        self.version = version;
    }

    pub fn dialect(&self) -> DialectType {
        self.driver_id
            .as_ref()
            .map(|id| DialectType::from_driver_id(id))
            .unwrap_or(DialectType::Generic)
    }

    pub fn line_count(&self) -> usize {
        self.content.len_lines()
    }

    pub fn offset_to_position(&self, byte_offset: usize) -> tower_lsp::lsp_types::Position {
        let clamped_byte = byte_offset.min(self.content.len_bytes());
        let char_idx = self.content.byte_to_char(clamped_byte);
        let line = self.content.char_to_line(char_idx);
        let line_start_char = self.content.line_to_char(line);
        let char_in_line = char_idx.saturating_sub(line_start_char);
        let line_slice = self.content.line(line);
        let utf16_col = line_slice.char_to_utf16_cu(char_in_line.min(line_slice.len_chars()));
        tower_lsp::lsp_types::Position {
            line: line as u32,
            character: utf16_col as u32,
        }
    }

    pub fn position_to_char_offset(&self, position: tower_lsp::lsp_types::Position) -> usize {
        let line = (position.line as usize).min(self.content.len_lines().saturating_sub(1));
        let line_start = self.content.line_to_char(line);
        let line_slice = self.content.line(line);
        let utf16_col = (position.character as usize).min(line_slice.len_utf16_cu());
        let char_in_line = line_slice.utf16_cu_to_char(utf16_col);
        line_start + char_in_line
    }

    /// Convert an LSP UTF-16 Position to a valid UTF-8 byte offset into `self.text()`.
    pub fn position_to_byte_offset(&self, position: tower_lsp::lsp_types::Position) -> usize {
        let char_offset = self.position_to_char_offset(position);
        self.content.char_to_byte(char_offset)
    }

    pub fn position_to_offset(&self, position: tower_lsp::lsp_types::Position) -> usize {
        self.position_to_byte_offset(position)
    }
}

#[derive(Debug, Default)]
pub struct DocumentManager {
    documents: DashMap<Url, Document>,
}

impl DocumentManager {
    pub fn new() -> Self {
        Self {
            documents: DashMap::new(),
        }
    }

    pub fn open(&self, uri: Url, content: String, version: i32) {
        let doc = Document::new(uri.clone(), content, version);
        self.documents.insert(uri, doc);
    }

    pub fn update(&self, uri: &Url, content: String, version: i32) {
        if let Some(mut doc) = self.documents.get_mut(uri) {
            doc.update(content, version);
        }
    }

    pub fn close(&self, uri: &Url) {
        self.documents.remove(uri);
    }

    pub fn get(&self, uri: &Url) -> Option<dashmap::mapref::one::Ref<'_, Url, Document>> {
        self.documents.get(uri)
    }

    pub fn set_driver(&self, uri: &Url, driver_id: String) {
        if let Some(mut doc) = self.documents.get_mut(uri) {
            doc.driver_id = Some(driver_id);
        }
    }

    pub fn set_connection(&self, uri: &Url, connection_id: String) {
        if let Some(mut doc) = self.documents.get_mut(uri) {
            doc.connection_id = Some(connection_id);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_document_creation() {
        let uri = Url::parse("file:///test.sql").unwrap();
        let doc = Document::new(uri.clone(), "SELECT * FROM users".to_string(), 1);

        assert_eq!(doc.text(), "SELECT * FROM users");
        assert_eq!(doc.version, 1);
        assert_eq!(doc.dialect(), DialectType::Generic);
    }

    #[test]
    fn test_document_with_driver() {
        let uri = Url::parse("file:///test.sql").unwrap();
        let mut doc = Document::new(uri, "SELECT * FROM users".to_string(), 1);
        doc.driver_id = Some("postgresql".to_string());

        assert_eq!(doc.dialect(), DialectType::PostgreSql);
    }

    #[test]
    fn test_offset_position_conversion() {
        let uri = Url::parse("file:///test.sql").unwrap();
        let doc = Document::new(uri, "SELECT *\nFROM users\nWHERE id = 1".to_string(), 1);

        let pos = doc.offset_to_position(9);
        assert_eq!(pos.line, 1);
        assert_eq!(pos.character, 0);

        let offset = doc.position_to_offset(tower_lsp::lsp_types::Position {
            line: 1,
            character: 5,
        });
        assert_eq!(offset, 14);
    }

    #[test]
    fn test_non_ascii_utf16_to_utf8_byte_offset_no_panic() {
        let uri = Url::parse("file:///korean.sql").unwrap();
        let sql = "SELECT 한글, '🐻' FROM t";
        let doc = Document::new(uri, sql.to_string(), 1);
        let text = doc.text();

        // "SELECT 한글" has 9 UTF-16 code units, 13 UTF-8 bytes
        let pos_kr = tower_lsp::lsp_types::Position { line: 0, character: 9 };
        let byte_kr = doc.position_to_offset(pos_kr);
        assert!(text.is_char_boundary(byte_kr));
        assert_eq!(&text[..byte_kr], "SELECT 한글");

        // Surrogate pair '🐻' is 2 UTF-16 code units, 4 UTF-8 bytes
        let pos_after_emoji = tower_lsp::lsp_types::Position { line: 0, character: 15 };
        let byte_after_emoji = doc.position_to_offset(pos_after_emoji);
        assert!(text.is_char_boundary(byte_after_emoji));
        assert_eq!(&text[..byte_after_emoji], "SELECT 한글, '🐻'");

        // Round-trip byte offset -> UTF-16 position -> byte offset
        assert_eq!(doc.offset_to_position(byte_after_emoji), pos_after_emoji);

        // Completion at Korean / emoji offsets must not panic
        let _ = crate::lsp::completion::CompletionProvider::get_completions_with_schema(
            &text,
            byte_kr,
            doc.dialect(),
            None,
        );
    }

    #[test]
    fn test_document_manager() {
        let manager = DocumentManager::new();
        let uri = Url::parse("file:///test.sql").unwrap();

        manager.open(uri.clone(), "SELECT 1".to_string(), 1);
        assert!(manager.get(&uri).is_some());

        manager.update(&uri, "SELECT 2".to_string(), 2);
        assert_eq!(manager.get(&uri).unwrap().text(), "SELECT 2");

        manager.close(&uri);
        assert!(manager.get(&uri).is_none());
    }
}
