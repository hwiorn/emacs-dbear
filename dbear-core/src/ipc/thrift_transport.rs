#![allow(dead_code)]
use anyhow::Result;
use std::io::Cursor;

use thrift::protocol::{TBinaryInputProtocol, TBinaryOutputProtocol, TSerializable};

use crate::generated::{
    BeginTransactionRequest, CancelQueryRequest, CheckDriverRequest, CommitRequest, ConnectRequest,
    DisconnectRequest, DownloadDriverRequest, ExecuteQueryRequest, FetchMoreRequest,
    GetCompletionsRequest, GetConnectionInfoRequest, GetMetadataRequest, RollbackRequest,
    SqlParameter, SqlParameterType,
};

pub fn serialize_thrift<T: TSerializable>(value: &T) -> Result<Vec<u8>> {
    let mut buffer = Vec::new();
    let mut cursor = Cursor::new(&mut buffer);
    let mut o_prot = TBinaryOutputProtocol::new(&mut cursor, true);
    value.write_to_out_protocol(&mut o_prot)?;
    Ok(buffer)
}

pub fn serialize_thrift_with_type<T: TSerializable>(
    request_type: u8,
    value: &T,
) -> Result<Vec<u8>> {
    let mut buffer = vec![request_type];
    let thrift_bytes = serialize_thrift(value)?;
    buffer.extend(thrift_bytes);
    Ok(buffer)
}

pub fn deserialize_thrift<T: TSerializable>(data: &[u8]) -> Result<T> {
    let mut cursor = Cursor::new(data);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);
    let value = T::read_from_in_protocol(&mut i_prot)?;
    Ok(value)
}

pub fn create_connect_request(
    connection_id: String,
    driver: String,
    url: String,
    user: Option<String>,
    password: Option<String>,
    properties: std::collections::BTreeMap<String, String>,
) -> ConnectRequest {
    ConnectRequest::new(connection_id, driver, url, user, password, properties)
}

pub fn create_execute_query_request(
    connection_id: String,
    sql: String,
    parameters: Vec<SqlParameter>,
    fetch_size: i32,
) -> ExecuteQueryRequest {
    ExecuteQueryRequest::new(connection_id, sql, parameters, fetch_size, None)
}

pub fn create_fetch_more_request(
    connection_id: String,
    cursor_id: String,
    fetch_size: i32,
) -> FetchMoreRequest {
    FetchMoreRequest::new(connection_id, cursor_id, fetch_size)
}

pub fn create_disconnect_request(connection_id: String) -> DisconnectRequest {
    DisconnectRequest::new(connection_id)
}

pub fn create_get_connection_info_request(connection_id: String) -> GetConnectionInfoRequest {
    GetConnectionInfoRequest::new(connection_id)
}

pub fn create_cancel_query_request(connection_id: String) -> CancelQueryRequest {
    CancelQueryRequest::new(connection_id)
}

pub fn create_begin_transaction_request(connection_id: String) -> BeginTransactionRequest {
    BeginTransactionRequest::new(connection_id)
}

pub fn create_commit_request(connection_id: String) -> CommitRequest {
    CommitRequest::new(connection_id)
}

pub fn create_rollback_request(connection_id: String) -> RollbackRequest {
    RollbackRequest::new(connection_id)
}

pub fn create_check_driver_request(driver_id: String) -> CheckDriverRequest {
    CheckDriverRequest::new(driver_id)
}

pub fn create_download_driver_request(driver_id: String) -> DownloadDriverRequest {
    DownloadDriverRequest::new(driver_id)
}

pub fn create_get_metadata_request(
    connection_id: String,
    catalog: Option<String>,
    schema: Option<String>,
    table: Option<String>,
) -> GetMetadataRequest {
    GetMetadataRequest::new(connection_id, catalog, schema, table)
}

pub fn create_get_completions_request(
    connection_id: String,
    prefix: String,
    context: String,
) -> GetCompletionsRequest {
    GetCompletionsRequest::new(connection_id, prefix, context)
}

pub fn create_sql_parameter_null() -> SqlParameter {
    SqlParameter::new(SqlParameterType::NULL, None, None, None, None, None)
}

pub fn create_sql_parameter_bool(value: bool) -> SqlParameter {
    SqlParameter::new(
        SqlParameterType::BOOLEAN,
        Some(value),
        None,
        None,
        None,
        None,
    )
}

pub fn create_sql_parameter_int(value: i32) -> SqlParameter {
    SqlParameter::new(SqlParameterType::INT, None, Some(value), None, None, None)
}

pub fn create_sql_parameter_long(value: i64) -> SqlParameter {
    SqlParameter::new(SqlParameterType::LONG, None, None, Some(value), None, None)
}

pub fn create_sql_parameter_double(value: f64) -> SqlParameter {
    SqlParameter::new(
        SqlParameterType::DOUBLE,
        None,
        None,
        None,
        Some(value.into()),
        None,
    )
}

pub fn create_sql_parameter_string(value: String) -> SqlParameter {
    SqlParameter::new(
        SqlParameterType::STRING,
        None,
        None,
        None,
        None,
        Some(value),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::generated::DriverInfo;

    #[test]
    fn test_serialize_connect_request() {
        let request = create_connect_request(
            "conn-1".to_string(),
            "sqlite".to_string(),
            "jdbc:sqlite::memory:".to_string(),
            None,
            None,
            std::collections::BTreeMap::new(),
        );

        let bytes = serialize_thrift(&request).unwrap();
        assert!(!bytes.is_empty());

        let deserialized: ConnectRequest = deserialize_thrift(&bytes).unwrap();
        assert_eq!(deserialized.connection_id, "conn-1");
        assert_eq!(deserialized.driver, "sqlite");
    }

    #[test]
    fn test_serialize_driver_info() {
        let driver = DriverInfo::new(
            "sqlite".to_string(),
            "SQLite".to_string(),
            "3.45.0".to_string(),
            "org.sqlite.JDBC".to_string(),
            true,
            None,
            Some("jdbc:sqlite:{database}".to_string()),
        );

        let bytes = serialize_thrift(&driver).unwrap();
        assert!(!bytes.is_empty());

        let deserialized: DriverInfo = deserialize_thrift(&bytes).unwrap();
        assert_eq!(deserialized.id, "sqlite");
        assert!(deserialized.available);
    }
}
