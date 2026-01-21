package org.dbear.plugin.api.model;

public final class IndexInfo {
    private final String name;
    private final String tableName;
    private final String columnName;
    private final boolean nonUnique;
    private final int ordinalPosition;
    private final String type;

    private IndexInfo(Builder builder) {
        this.name = builder.name;
        this.tableName = builder.tableName;
        this.columnName = builder.columnName;
        this.nonUnique = builder.nonUnique;
        this.ordinalPosition = builder.ordinalPosition;
        this.type = builder.type;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getColumnName() { return columnName; }
    public boolean isNonUnique() { return nonUnique; }
    public int getOrdinalPosition() { return ordinalPosition; }
    public String getType() { return type; }

    public static final class Builder {
        private String name;
        private String tableName;
        private String columnName;
        private boolean nonUnique = true;
        private int ordinalPosition;
        private String type;

        public Builder name(String name) { this.name = name; return this; }
        public Builder tableName(String tableName) { this.tableName = tableName; return this; }
        public Builder columnName(String columnName) { this.columnName = columnName; return this; }
        public Builder nonUnique(boolean nonUnique) { this.nonUnique = nonUnique; return this; }
        public Builder ordinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; return this; }
        public Builder type(String type) { this.type = type; return this; }
        public IndexInfo build() { return new IndexInfo(this); }
    }
}
