package org.dbear.plugin.api.model;

public final class SchemaInfo {
    private final String name;
    private final String catalog;
    private final String remarks;

    private SchemaInfo(Builder builder) {
        this.name = builder.name;
        this.catalog = builder.catalog;
        this.remarks = builder.remarks;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getCatalog() { return catalog; }
    public String getRemarks() { return remarks; }

    public static final class Builder {
        private String name;
        private String catalog;
        private String remarks;

        public Builder name(String name) { this.name = name; return this; }
        public Builder catalog(String catalog) { this.catalog = catalog; return this; }
        public Builder remarks(String remarks) { this.remarks = remarks; return this; }
        public SchemaInfo build() { return new SchemaInfo(this); }
    }
}
