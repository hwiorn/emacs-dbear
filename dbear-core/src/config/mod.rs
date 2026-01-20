use anyhow::Result;
use duckdb::{params, Connection};
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM};
use ring::rand::{SecureRandom, SystemRandom};
use serde::{Deserialize, Serialize};

#[derive(Debug, Serialize, Deserialize)]
pub struct ConnectionConfig {
    pub id: String,
    pub name: String,
    pub driver: String,
    pub host: Option<String>,
    pub port: Option<u16>,
    pub database: String,
    pub user: Option<String>,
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
            CREATE TABLE IF NOT EXISTS query_history (
                id INTEGER PRIMARY KEY,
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
        let mut stmt = self
            .conn
            .prepare("SELECT config_encrypted FROM connections WHERE id = ?")?;

        let result: Option<Vec<u8>> = stmt.query_row(params![id], |row| row.get(0)).ok();

        match result {
            Some(encrypted) => {
                let decrypted = self.decrypt(&encrypted)?;
                let config: ConnectionConfig = serde_json::from_slice(&decrypted)?;
                Ok(Some(config))
            }
            None => Ok(None),
        }
    }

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
    use tempfile::NamedTempFile;

    #[test]
    fn test_config_store_roundtrip() {
        let temp_file = NamedTempFile::new().unwrap();
        let key = [0u8; 32];

        let store = ConfigStore::open(temp_file.path().to_str().unwrap(), &key).unwrap();

        let config = ConnectionConfig {
            id: "test-1".to_string(),
            name: "Test Connection".to_string(),
            driver: "postgresql".to_string(),
            host: Some("localhost".to_string()),
            port: Some(5432),
            database: "testdb".to_string(),
            user: Some("testuser".to_string()),
        };

        store.save_connection(&config, Some("secret")).unwrap();

        let loaded = store.load_connection("test-1").unwrap().unwrap();
        assert_eq!(loaded.name, "Test Connection");
        assert_eq!(loaded.driver, "postgresql");
    }

    #[test]
    fn test_encryption_roundtrip() {
        let key = [42u8; 32];
        let unbound_key = UnboundKey::new(&AES_256_GCM, &key).unwrap();
        let less_safe_key = LessSafeKey::new(unbound_key);

        let temp_file = NamedTempFile::new().unwrap();
        let store = ConfigStore::open(temp_file.path().to_str().unwrap(), &key).unwrap();

        let plaintext = b"Hello, World!";
        let encrypted = store.encrypt(plaintext).unwrap();
        let decrypted = store.decrypt(&encrypted).unwrap();

        assert_eq!(plaintext.to_vec(), decrypted);
    }
}
