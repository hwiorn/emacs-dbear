pub mod types;
pub mod provider;
pub mod cache;

// Re-export all types for external use
pub use types::{
    // Core types
    CatalogInfo, SchemaInfo, TableInfo, TableType, ColumnInfo,
    // Index and constraint types
    IndexInfo, ConstraintInfo, ConstraintType,
    // Trigger type
    TriggerInfo,
    // Procedure types
    ProcedureInfo, ProcedureType, ParameterInfo, ParameterMode,
    // Sequence type
    SequenceInfo,
    // Database admin types
    ExtensionInfo, RoleInfo, TablespaceInfo, SessionInfo, LockInfo,
};
pub use provider::SchemaProvider;
pub use cache::SchemaCache;
