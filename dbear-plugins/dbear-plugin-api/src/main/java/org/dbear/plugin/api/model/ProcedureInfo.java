package org.dbear.plugin.api.model;

public final class ProcedureInfo {
    private final String name;
    private final String schema;
    private final String catalog;
    private final String type;
    private final String remarks;

    private ProcedureInfo(Builder builder) {
        this.name = builder.name;
        this.schema = builder.schema;
        this.catalog = builder.catalog;
        this.type = builder.type;
        this.remarks = builder.remarks;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getSchema() { return schema; }
    public String getCatalog() { return catalog; }
    public String getType() { return type; }
    public String getRemarks() { return remarks; }

    public static final class Builder {
        private String name;
        private String schema;
        private String catalog;
        private String type = "PROCEDURE";
        private String remarks;

        public Builder name(String name) { this.name = name; return this; }
        public Builder schema(String schema) { this.schema = schema; return this; }
        public Builder catalog(String catalog) { this.catalog = catalog; return this; }
        public Builder type(String type) { this.type = type; return this; }
        public Builder remarks(String remarks) { this.remarks = remarks; return this; }
        public ProcedureInfo build() { return new ProcedureInfo(this); }
    }
}
