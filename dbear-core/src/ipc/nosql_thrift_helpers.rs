//! Thrift-serializable helper structs for NoSQL bridge operations.
//!
//! These structs produce wire-compatible binary with the auto-generated
//! `NoSqlService.*_args` and `*_result` Thrift types that are private
//! in the generated code.  They are used exclusively by `ThriftBridgeManager`
//! to send/receive NoSQL requests through the same socket pool as SQL ops.

use anyhow::Result;
use thrift::protocol::{
    TFieldIdentifier, TInputProtocol, TListIdentifier, TOutputProtocol, TSerializable,
    TStructIdentifier, TType,
};

use crate::ipc::thrift_transport::deserialize_thrift;

// ---------------------------------------------------------------------------
// Request helpers (binary-compatible with NoSqlService.*_args)
// ---------------------------------------------------------------------------

/// connection_id (field 1: String), key (field 2: String), seconds (field 3: i64)
/// Wire-compatible with: kvExpire_args
pub struct KvExpireRequest {
    pub connection_id: String,
    pub key: String,
    pub seconds: i64,
}

impl TSerializable for KvExpireRequest {
    fn read_from_in_protocol(_: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }
    fn write_to_out_protocol(&self, o: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        o.write_struct_begin(&TStructIdentifier::new("kvExpire_args"))?;
        o.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        o.write_string(&self.connection_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("key", TType::String, 2))?;
        o.write_string(&self.key)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("seconds", TType::I64, 3))?;
        o.write_i64(self.seconds)?;
        o.write_field_end()?;
        o.write_field_stop()?;
        o.write_struct_end()
    }
}

/// connection_id (1), labels (2: list<string>), properties (3: string/JSON)
/// Wire-compatible with: graphCreateNode_args
pub struct GraphCreateNodeRequest {
    pub connection_id: String,
    pub labels: Vec<String>,
    pub properties: String,
}

impl TSerializable for GraphCreateNodeRequest {
    fn read_from_in_protocol(_: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }
    fn write_to_out_protocol(&self, o: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        o.write_struct_begin(&TStructIdentifier::new("graphCreateNode_args"))?;
        o.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        o.write_string(&self.connection_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("labels", TType::List, 2))?;
        o.write_list_begin(&TListIdentifier::new(TType::String, self.labels.len() as i32))?;
        for label in &self.labels {
            o.write_string(label)?;
        }
        o.write_list_end()?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("properties", TType::String, 3))?;
        o.write_string(&self.properties)?;
        o.write_field_end()?;
        o.write_field_stop()?;
        o.write_struct_end()
    }
}

/// connection_id (1), start_node_id (2), end_node_id (3), type_ (4), properties (5)
/// Wire-compatible with: graphCreateRelationship_args
pub struct GraphCreateRelRequest {
    pub connection_id: String,
    pub start_node_id: String,
    pub end_node_id: String,
    pub rel_type: String,
    pub properties: String,
}

impl TSerializable for GraphCreateRelRequest {
    fn read_from_in_protocol(_: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }
    fn write_to_out_protocol(&self, o: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        o.write_struct_begin(&TStructIdentifier::new("graphCreateRelationship_args"))?;
        o.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        o.write_string(&self.connection_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("startNodeId", TType::String, 2))?;
        o.write_string(&self.start_node_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("endNodeId", TType::String, 3))?;
        o.write_string(&self.end_node_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("type", TType::String, 4))?;
        o.write_string(&self.rel_type)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("properties", TType::String, 5))?;
        o.write_string(&self.properties)?;
        o.write_field_end()?;
        o.write_field_stop()?;
        o.write_struct_end()
    }
}

/// connection_id (1), database (2: string)
/// Wire-compatible with: listCollections_args
pub struct ConnIdDatabaseRequest {
    pub connection_id: String,
    pub database: String,
}

impl TSerializable for ConnIdDatabaseRequest {
    fn read_from_in_protocol(_: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }
    fn write_to_out_protocol(&self, o: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        o.write_struct_begin(&TStructIdentifier::new("request_args"))?;
        o.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        o.write_string(&self.connection_id)?;
        o.write_field_end()?;
        o.write_field_begin(&TFieldIdentifier::new("database", TType::String, 2))?;
        o.write_string(&self.database)?;
        o.write_field_end()?;
        o.write_field_stop()?;
        o.write_struct_end()
    }
}

// ---------------------------------------------------------------------------
// Response helpers (binary-compatible with NoSqlService.*_result)
// ---------------------------------------------------------------------------

/// Parse a Thrift result struct whose field 0 is a list<string>.
/// Wire-compatible with: listDatabases_result, graphListLabels_result,
/// graphListRelationshipTypes_result, graphListPropertyKeys_result
/// Generic 3-string Thrift args wrapper (fields 1, 2, 3).
pub struct ThreeStringArgs {
    pub f1: String,
    pub f2: String,
    pub f3: String,
}

impl TSerializable for ThreeStringArgs {
    fn read_from_in_protocol(_i_prot: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }

    fn write_to_out_protocol(&self, o_prot: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        let struct_ident = TStructIdentifier::new("ThreeStringArgs");
        o_prot.write_struct_begin(&struct_ident)?;
        o_prot.write_field_begin(&TFieldIdentifier::new("f1", TType::String, 1))?;
        o_prot.write_string(&self.f1)?;
        o_prot.write_field_end()?;
        o_prot.write_field_begin(&TFieldIdentifier::new("f2", TType::String, 2))?;
        o_prot.write_string(&self.f2)?;
        o_prot.write_field_end()?;
        o_prot.write_field_begin(&TFieldIdentifier::new("f3", TType::String, 3))?;
        o_prot.write_string(&self.f3)?;
        o_prot.write_field_end()?;
        o_prot.write_field_stop()?;
        o_prot.write_struct_end()
    }
}

/// Generic 1-required-string + 1-optional-string Thrift args wrapper (fields 1, 2).
pub struct ConnIdOptionalStringArgs {
    pub connection_id: String,
    pub optional_arg: Option<String>,
}

impl TSerializable for ConnIdOptionalStringArgs {
    fn read_from_in_protocol(_i_prot: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }

    fn write_to_out_protocol(&self, o_prot: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        let struct_ident = TStructIdentifier::new("ConnIdOptionalStringArgs");
        o_prot.write_struct_begin(&struct_ident)?;
        o_prot.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        o_prot.write_string(&self.connection_id)?;
        o_prot.write_field_end()?;
        if let Some(ref val) = self.optional_arg {
            o_prot.write_field_begin(&TFieldIdentifier::new("arg", TType::String, 2))?;
            o_prot.write_string(val)?;
            o_prot.write_field_end()?;
        }
        o_prot.write_field_stop()?;
        o_prot.write_struct_end()
    }
}

/// Generic single-struct Thrift service args wrapper (field 1: request).
pub struct SingleStructArgs<T: TSerializable> {
    pub request: T,
}

impl<T: TSerializable> TSerializable for SingleStructArgs<T> {
    fn read_from_in_protocol(_i_prot: &mut dyn TInputProtocol) -> thrift::Result<Self> {
        Err(thrift::Error::Protocol(thrift::ProtocolError::new(
            thrift::ProtocolErrorKind::NotImplemented,
            "read not needed for request-only struct",
        )))
    }

    fn write_to_out_protocol(&self, o_prot: &mut dyn TOutputProtocol) -> thrift::Result<()> {
        let struct_ident = TStructIdentifier::new("SingleStructArgs");
        o_prot.write_struct_begin(&struct_ident)?;
        o_prot.write_field_begin(&TFieldIdentifier::new("request", TType::Struct, 1))?;
        self.request.write_to_out_protocol(o_prot)?;
        o_prot.write_field_end()?;
        o_prot.write_field_stop()?;
        o_prot.write_struct_end()
    }
}

pub fn parse_string_list_result(payload: &[u8]) -> Result<Vec<String>> {
    // The result struct has field 0 = list<string> (success) or field 1 = DBearException
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<Vec<String>> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::List if field_ident.id == Some(0) => {
                let list_ident = i_prot.read_list_begin()?;
                let mut items = Vec::with_capacity(list_ident.size as usize);
                for _ in 0..list_ident.size {
                    items.push(i_prot.read_string()?);
                }
                i_prot.read_list_end()?;
                result = Some(items);
            }
            TType::Struct if field_ident.id == Some(1) => {
                // DBearException - read and convert to error
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct whose field 0 is a list<struct>.
/// Deserializes each element as T.  Used for listCollections_result,
/// vectorListCollections_result, etc.
pub fn parse_struct_list_result<T: TSerializable>(payload: &[u8]) -> Result<Vec<T>> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<Vec<T>> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::List if field_ident.id == Some(0) => {
                let list_ident = i_prot.read_list_begin()?;
                let mut items = Vec::with_capacity(list_ident.size as usize);
                for _ in 0..list_ident.size {
                    let item = T::read_from_in_protocol(&mut i_prot)?;
                    items.push(item);
                }
                i_prot.read_list_end()?;
                result = Some(items);
            }
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct whose field 0 is an i64.
/// Wire-compatible with: kvTtl_result
pub fn parse_i64_result(payload: &[u8]) -> Result<i64> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<i64> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::I64 if field_ident.id == Some(0) => {
                result = Some(i_prot.read_i64()?);
            }
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct whose field 0 is a bool.
/// Wire-compatible with: kvExpire_result
pub fn parse_bool_result(payload: &[u8]) -> Result<bool> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<bool> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::Bool if field_ident.id == Some(0) => {
                result = Some(i_prot.read_bool()?);
            }
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct whose field 0 is a string.
/// Wire-compatible with: kvType_result
pub fn parse_string_result(payload: &[u8]) -> Result<String> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<String> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::String if field_ident.id == Some(0) => {
                result = Some(i_prot.read_string()?);
            }
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct whose field 0 is a struct T.
/// Wire-compatible with: graphCreateNode_result (T=GraphNode),
/// graphCreateRelationship_result (T=GraphRelationship)
pub fn parse_struct_result<T: TSerializable>(payload: &[u8]) -> Result<T> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;
    let mut result: Option<T> = None;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::Struct if field_ident.id == Some(0) => {
                result = Some(T::read_from_in_protocol(&mut i_prot)?);
            }
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;

    result.ok_or_else(|| anyhow::anyhow!("No result in response"))
}

/// Parse a Thrift result struct with void return (only has error field 1).
/// Wire-compatible with: ping_result, graphDeleteNode_result, graphDeleteRelationship_result
pub fn parse_void_result(payload: &[u8]) -> Result<()> {
    use std::io::Cursor;
    use thrift::protocol::TBinaryInputProtocol;

    let mut cursor = Cursor::new(payload);
    let mut i_prot = TBinaryInputProtocol::new(&mut cursor, true);

    i_prot.read_struct_begin()?;

    loop {
        let field_ident = i_prot.read_field_begin()?;
        if field_ident.field_type == TType::Stop {
            break;
        }
        match field_ident.field_type {
            TType::Struct if field_ident.id == Some(1) => {
                let err: crate::generated::DBearError = TSerializable::read_from_in_protocol(&mut i_prot)?;
                i_prot.read_field_end()?;
                i_prot.read_struct_end()?;
                return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
            }
            _ => {
                i_prot.skip(field_ident.field_type)?;
            }
        }
        i_prot.read_field_end()?;
    }
    i_prot.read_struct_end()?;
    Ok(())
}

/// Generic response parser: reads status byte, dispatches to payload parser.
pub fn parse_nosql_response_with<T, F>(response_bytes: &[u8], parser: F) -> Result<T>
where
    F: FnOnce(&[u8]) -> Result<T>,
{
    if response_bytes.is_empty() {
        return Err(anyhow::anyhow!("Empty response from Java bridge"));
    }

    let status = response_bytes[0];
    let payload = &response_bytes[1..];

    if status == 0 {
        parser(payload)
    } else {
        if payload.is_empty() {
            return Err(anyhow::anyhow!("Unknown error from Java bridge"));
        }
        let error: crate::generated::DBearError = deserialize_thrift(payload)?;
        Err(anyhow::anyhow!("{}: {}", error.code, error.message))
    }
}
