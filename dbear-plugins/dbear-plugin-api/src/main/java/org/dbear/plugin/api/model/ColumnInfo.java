package org.dbear.plugin.api.model;

public final class ColumnInfo {
    private final String name;
    private final String dataType;
    private final String typeName;
    private final Integer size;
    private final Integer decimalDigits;
    private final boolean nullable;
    private final String remarks;
    private final String defaultValue;
    private final int ordinalPosition;
    private final boolean autoIncrement;

    private ColumnInfo(Builder builder) {
        this.name = builder.name;
        this.dataType = builder.dataType;
        this.typeName = builder.typeName;
        this.size = builder.size;
        this.decimalDigits = builder.decimalDigits;
        this.nullable = builder.nullable;
        this.remarks = builder.remarks;
        this.defaultValue = builder.defaultValue;
        this.ordinalPosition = builder.ordinalPosition;
        this.autoIncrement = builder.autoIncrement;
    }

    public static Builder builder() { return new Builder(); }

    public String getName() { return name; }
    public String getDataType() { return dataType; }
    public String getTypeName() { return typeName; }
    public Integer getSize() { return size; }
    public Integer getDecimalDigits() { return decimalDigits; }
    public boolean isNullable() { return nullable; }
    public String getRemarks() { return remarks; }
    public String getDefaultValue() { return defaultValue; }
    public int getOrdinalPosition() { return ordinalPosition; }
    public boolean isAutoIncrement() { return autoIncrement; }

    public static final class Builder {
        private String name;
        private String dataType;
        private String typeName;
        private Integer size;
        private Integer decimalDigits;
        private boolean nullable = true;
        private String remarks;
        private String defaultValue;
        private int ordinalPosition;
        private boolean autoIncrement;

        public Builder name(String name) { this.name = name; return this; }
        public Builder dataType(String dataType) { this.dataType = dataType; return this; }
        public Builder typeName(String typeName) { this.typeName = typeName; return this; }
        public Builder size(Integer size) { this.size = size; return this; }
        public Builder decimalDigits(Integer decimalDigits) { this.decimalDigits = decimalDigits; return this; }
        public Builder nullable(boolean nullable) { this.nullable = nullable; return this; }
        public Builder remarks(String remarks) { this.remarks = remarks; return this; }
        public Builder defaultValue(String defaultValue) { this.defaultValue = defaultValue; return this; }
        public Builder ordinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; return this; }
        public Builder autoIncrement(boolean autoIncrement) { this.autoIncrement = autoIncrement; return this; }
        public ColumnInfo build() { return new ColumnInfo(this); }
    }
}
