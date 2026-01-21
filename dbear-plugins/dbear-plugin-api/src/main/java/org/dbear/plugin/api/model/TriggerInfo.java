package org.dbear.plugin.api.model;

public final class TriggerInfo {
    private final String name;
    private final String tableName;
    private final String schema;
    private final String catalog;
    private final String timing;
    private final String event;
    private final String remarks;

    private TriggerInfo(Builder builder) {
        this.name = builder.name;
        this.tableName = builder.tableName;
        this.schema = builder.schema;
        this.catalog = builder.catalog;
        this.timing = builder.timing;
        this.event = builder.event;
        this.remarks = builder.remarks;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getSchema() { return schema; }
    public String getCatalog() { return catalog; }
    public String getTiming() { return timing; }
    public String getEvent() { return event; }
    public String getRemarks() { return remarks; }

    public static final class Builder {
        private String name;
        private String tableName;
        private String schema;
        private String catalog;
        private String timing;
        private String event;
        private String remarks;

        public Builder name(String name) { this.name = name; return this; }
        public Builder tableName(String tableName) { this.tableName = tableName; return this; }
        public Builder schema(String schema) { this.schema = schema; return this; }
        public Builder catalog(String catalog) { this.catalog = catalog; return this; }
        public Builder timing(String timing) { this.timing = timing; return this; }
        public Builder event(String event) { this.event = event; return this; }
        public Builder remarks(String remarks) { this.remarks = remarks; return this; }
        public TriggerInfo build() { return new TriggerInfo(this); }
    }
}
