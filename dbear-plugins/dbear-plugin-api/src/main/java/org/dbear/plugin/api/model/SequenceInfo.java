package org.dbear.plugin.api.model;

public final class SequenceInfo {
    private final String name;
    private final String schema;
    private final String catalog;
    private final Long currentValue;
    private final Long incrementBy;

    private SequenceInfo(Builder builder) {
        this.name = builder.name;
        this.schema = builder.schema;
        this.catalog = builder.catalog;
        this.currentValue = builder.currentValue;
        this.incrementBy = builder.incrementBy;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getSchema() { return schema; }
    public String getCatalog() { return catalog; }
    public Long getCurrentValue() { return currentValue; }
    public Long getIncrementBy() { return incrementBy; }

    public static final class Builder {
        private String name;
        private String schema;
        private String catalog;
        private Long currentValue;
        private Long incrementBy;

        public Builder name(String name) { this.name = name; return this; }
        public Builder schema(String schema) { this.schema = schema; return this; }
        public Builder catalog(String catalog) { this.catalog = catalog; return this; }
        public Builder currentValue(Long currentValue) { this.currentValue = currentValue; return this; }
        public Builder incrementBy(Long incrementBy) { this.incrementBy = incrementBy; return this; }
        public SequenceInfo build() { return new SequenceInfo(this); }
    }
}
