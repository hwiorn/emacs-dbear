use anyhow::Result;
use duckdb::{params, Connection};
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM};
use ring::rand::{SecureRandom, SystemRandom};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Serialize, Deserialize)]
pub struct ConnectionConfig {
    pub id: String,
    pub name: String,
    pub driver: String,
    pub host: Option<String>,
    pub port: Option<u16>,
    pub database: String,
    pub user: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub properties: Option<HashMap<String, String>>,
}

pub struct ConfigStore {
    conn: Connection,
    key: LessSafeKey,
}

impl ConfigStore {
    pub fn open(path: &str, master_key: &[u8; 32]) -> Result<Self> {
        let conn = Connection::open(path)?;

        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS connections (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                driver TEXT NOT NULL,
                config_encrypted BLOB NOT NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            );
            CREATE SEQUENCE IF NOT EXISTS query_history_id_seq;
            CREATE TABLE IF NOT EXISTS query_history (
                id INTEGER PRIMARY KEY DEFAULT nextval('query_history_id_seq'),
                connection_id TEXT,
                sql TEXT NOT NULL,
                executed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                duration_ms INTEGER,
                row_count INTEGER
            );",
        )?;

        let unbound_key = UnboundKey::new(&AES_256_GCM, master_key)
            .map_err(|_| anyhow::anyhow!("Invalid key"))?;
        let key = LessSafeKey::new(unbound_key);

        Ok(Self { conn, key })
    }

    pub fn save_connection(&self, config: &ConnectionConfig, password: Option<&str>) -> Result<()> {
        let mut config_data = serde_json::to_vec(config)?;
        if let Some(pwd) = password {
            config_data.extend_from_slice(b"|PWD:");
            config_data.extend_from_slice(pwd.as_bytes());
        }

        let encrypted = self.encrypt(&config_data)?;

        self.conn.execute(
            "INSERT OR REPLACE INTO connections (id, name, driver, config_encrypted, updated_at) 
             VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)",
            params![config.id, config.name, config.driver, encrypted],
        )?;

        Ok(())
    }

    pub fn load_connection(&self, id: &str) -> Result<Option<ConnectionConfig>> {
        let (config, _password) = self.load_connection_internal(id)?;
        Ok(config)
    }

    /// Load connection config WITH the stored password (if any).
    /// Returns (config, Option<password>).
    pub fn load_connection_with_password(
        &self,
        id: &str,
    ) -> Result<(Option<ConnectionConfig>, Option<String>)> {
        self.load_connection_internal(id)
    }

    fn load_connection_internal(
        &self,
        id: &str,
    ) -> Result<(Option<ConnectionConfig>, Option<String>)> {
        let mut stmt = self
            .conn
            .prepare("SELECT config_encrypted FROM connections WHERE id = ?")?;

        let result: Option<Vec<u8>> = stmt.query_row(params![id], |row| row.get(0)).ok();

        match result {
            Some(encrypted) => {
                let decrypted = self.decrypt(&encrypted)?;

                // Parse JSON config, supporting optional |PWD:<password> suffix without
                // breaking when the JSON itself contains "|PWD:" inside a string value.
                if let Ok(config) = serde_json::from_slice::<ConnectionConfig>(&decrypted) {
                    return Ok((Some(config), None));
                }
                let mut parsed: Option<(ConnectionConfig, Option<String>)> = None;
                for (pos, w) in decrypted.windows(5).enumerate().rev() {
                    if w == b"|PWD:" {
                        if let Ok(config) = serde_json::from_slice::<ConnectionConfig>(&decrypted[..pos]) {
                            let pwd = String::from_utf8_lossy(&decrypted[pos + 5..]).to_string();
                            parsed = Some((config, Some(pwd)));
                            break;
                        }
                    }
                }
                if let Some((config, password)) = parsed {
                    Ok((Some(config), password))
                } else {
                    let config: ConnectionConfig = serde_json::from_slice(&decrypted)?;
                    Ok((Some(config), None))
                }
            }
            None => Ok((None, None)),
        }
    }

    #[allow(dead_code)]
    pub fn list_connections(&self) -> Result<Vec<(String, String, String)>> {
        let mut stmt = self
            .conn
            .prepare("SELECT id, name, driver FROM connections")?;
        let rows = stmt.query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))?;

        let mut connections = Vec::new();
        for row in rows {
            connections.push(row?);
        }
        Ok(connections)
    }

    pub fn list_connections_detailed(&self) -> Result<Vec<ConnectionConfig>> {
        let mut stmt = self.conn.prepare("SELECT id FROM connections")?;
        let rows = stmt.query_map([], |row| Ok(row.get::<_, String>(0)?))?;

        let mut connections = Vec::new();
        for row in rows {
            let id = row?;
            if let Ok(Some(config)) = self.load_connection(&id) {
                connections.push(config);
            }
        }
        Ok(connections)
    }

    /// Update an existing saved connection.  Merges provided fields into the
    /// stored config and re-encrypts.  Fields that are `None` are left unchanged.
    pub fn update_connection(
        &self,
        id: &str,
        driver: Option<&str>,
        name: Option<&str>,
        host: Option<Option<&str>>,
        port: Option<Option<u16>>,
        database: Option<&str>,
        user: Option<Option<&str>>,
        password: Option<Option<&str>>,
        save_password: Option<bool>,
        properties: Option<Option<&HashMap<String, String>>>,
    ) -> Result<()> {
        // Load existing config + password
        let (existing, existing_pwd) = self.load_connection_internal(id)?;
        let mut config = existing.ok_or_else(|| anyhow::anyhow!("Connection {} not found", id))?;

        // Merge fields
        if let Some(d) = driver {
            config.driver = d.to_string();
        }
        if let Some(n) = name {
            config.name = n.to_string();
        }
        if let Some(h) = host {
            config.host = h.map(|s| s.to_string());
        }
        if let Some(p) = port {
            config.port = p;
        }
        if let Some(db) = database {
            config.database = db.to_string();
        }
        if let Some(u) = user {
            config.user = u.map(|s| s.to_string());
        }
        if let Some(props) = properties {
            config.properties = props.map(|p| p.clone());
        }

        // Determine password to store
        let pwd_to_save = if let Some(pwd_opt) = password {
            // Caller explicitly provided a password value (or explicitly cleared it)
            if save_password.unwrap_or(true) {
                pwd_opt.map(|s| s.to_string())
            } else {
                None
            }
        } else if save_password == Some(false) {
            // Caller explicitly said don't save password — clear it
            None
        } else {
            // Keep whatever was stored before
            existing_pwd
        };

        self.save_connection(&config, pwd_to_save.as_deref())
    }

    pub fn delete_connection(&self, id: &str) -> Result<bool> {
        let rows_affected = self
            .conn
            .execute("DELETE FROM connections WHERE id = ?", params![id])?;
        Ok(rows_affected > 0)
    }

    pub fn add_to_history(&self, connection_id: &str, sql: &str) -> Result<()> {
        self.conn.execute(
            "INSERT INTO query_history (id, connection_id, sql, executed_at)
             VALUES (nextval('query_history_id_seq'), ?, ?, CURRENT_TIMESTAMP)",
            params![connection_id, sql],
        )?;
        Ok(())
    }

    pub fn get_history(
        &self,
        connection_id: Option<&str>,
        limit: u32,
    ) -> Result<Vec<(String, String)>> {
        let mut history = Vec::new();

        if let Some(conn_id) = connection_id {
            let mut stmt = self.conn.prepare(
                "SELECT sql, executed_at FROM query_history 
                 WHERE connection_id = ? 
                 ORDER BY executed_at DESC LIMIT ?",
            )?;
            let rows = stmt.query_map(params![conn_id, limit], |row| {
                Ok((row.get(0)?, row.get(1)?))
            })?;
            for row in rows {
                history.push(row?);
            }
        } else {
            let mut stmt = self.conn.prepare(
                "SELECT sql, executed_at FROM query_history 
                 ORDER BY executed_at DESC LIMIT ?",
            )?;
            let rows = stmt.query_map(params![limit], |row| Ok((row.get(0)?, row.get(1)?)))?;
            for row in rows {
                history.push(row?);
            }
        }

        Ok(history)
    }

    pub fn clear_history(&self, connection_id: Option<&str>) -> Result<usize> {
        let rows_affected = if let Some(conn_id) = connection_id {
            self.conn.execute(
                "DELETE FROM query_history WHERE connection_id = ?",
                params![conn_id],
            )?
        } else {
            self.conn.execute("DELETE FROM query_history", [])?
        };
        Ok(rows_affected)
    }

    fn encrypt(&self, plaintext: &[u8]) -> Result<Vec<u8>> {
        let rng = SystemRandom::new();
        let mut nonce_bytes = [0u8; 12];
        rng.fill(&mut nonce_bytes)
            .map_err(|_| anyhow::anyhow!("RNG failed"))?;

        let nonce = Nonce::assume_unique_for_key(nonce_bytes);
        let mut ciphertext = plaintext.to_vec();

        self.key
            .seal_in_place_append_tag(nonce, Aad::empty(), &mut ciphertext)
            .map_err(|_| anyhow::anyhow!("Encryption failed"))?;

        let mut result = nonce_bytes.to_vec();
        result.extend(ciphertext);
        Ok(result)
    }

    fn decrypt(&self, ciphertext: &[u8]) -> Result<Vec<u8>> {
        if ciphertext.len() < 12 {
            return Err(anyhow::anyhow!("Invalid ciphertext"));
        }

        let (nonce_bytes, encrypted) = ciphertext.split_at(12);
        let nonce = Nonce::assume_unique_for_key(nonce_bytes.try_into()?);

        let mut plaintext = encrypted.to_vec();
        self.key
            .open_in_place(nonce, Aad::empty(), &mut plaintext)
            .map_err(|_| anyhow::anyhow!("Decryption failed"))?;

        plaintext.truncate(plaintext.len() - 16);
        Ok(plaintext)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn test_config_store_roundtrip() {
        let temp_dir = TempDir::new().unwrap();
        let db_path = temp_dir.path().join("test_config.db");
        let key = [0u8; 32];

        let store = ConfigStore::open(db_path.to_str().unwrap(), &key).unwrap();

        let config = ConnectionConfig {
            id: "test-1".to_string(),
            name: "Test Connection".to_string(),
            driver: "postgresql".to_string(),
            host: Some("localhost".to_string()),
            port: Some(5432),
            database: "testdb".to_string(),
            user: Some("testuser".to_string()),
            properties: None,
        };

        store.save_connection(&config, Some("secret")).unwrap();

        let loaded = store.load_connection("test-1").unwrap().unwrap();
        assert_eq!(loaded.name, "Test Connection");
        assert_eq!(loaded.driver, "postgresql");

        let (loaded_with_pwd, pwd) = store.load_connection_with_password("test-1").unwrap();
        assert_eq!(loaded_with_pwd.unwrap().name, "Test Connection");
        assert_eq!(pwd, Some("secret".to_string()));

        let (_, no_pwd) = store.load_connection_with_password("nonexistent").unwrap();
        assert_eq!(no_pwd, None);
    }

    #[test]
    fn test_save_without_password() {
        let temp_dir = TempDir::new().unwrap();
        let db_path = temp_dir.path().join("test_no_pwd.db");
        let key = [0u8; 32];

        let store = ConfigStore::open(db_path.to_str().unwrap(), &key).unwrap();

        let config = ConnectionConfig {
            id: "test-nopwd".to_string(),
            name: "No Password".to_string(),
            driver: "sqlite".to_string(),
            host: None,
            port: None,
            database: "/tmp/test.db".to_string(),
            user: None,
            properties: None,
        };

        store.save_connection(&config, None).unwrap();

        let (loaded, pwd) = store.load_connection_with_password("test-nopwd").unwrap();
        assert!(loaded.is_some());
        assert_eq!(pwd, None);
    }

    #[test]
    fn test_encryption_roundtrip() {
        let key = [42u8; 32];

        let temp_dir = TempDir::new().unwrap();
        let db_path = temp_dir.path().join("test_encrypt.db");
        let store = ConfigStore::open(db_path.to_str().unwrap(), &key).unwrap();

        let plaintext = b"Hello, World!";
        let encrypted = store.encrypt(plaintext).unwrap();
        let decrypted = store.decrypt(&encrypted).unwrap();

        assert_eq!(plaintext.to_vec(), decrypted);
    }
}
