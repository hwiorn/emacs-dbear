package org.dbear.plugin.api.model;

public final class PrimaryKeyInfo {
    private final String columnName;
    private final int keySeq;
    private final String pkName;

    private PrimaryKeyInfo(Builder builder) {
        this.columnName = builder.columnName;
        this.keySeq = builder.keySeq;
        this.pkName = builder.pkName;
    }

    public static Builder builder() { return new Builder(); }

    public String getColumnName() { return columnName; }
    public int getKeySeq() { return keySeq; }
    public String getPkName() { return pkName; }

    public static final class Builder {
        private String columnName;
        private int keySeq;
        private String pkName;

        public Builder columnName(String columnName) { this.columnName = columnName; return this; }
        public Builder keySeq(int keySeq) { this.keySeq = keySeq; return this; }
        public Builder pkName(String pkName) { this.pkName = pkName; return this; }
        public PrimaryKeyInfo build() { return new PrimaryKeyInfo(this); }
    }
}
