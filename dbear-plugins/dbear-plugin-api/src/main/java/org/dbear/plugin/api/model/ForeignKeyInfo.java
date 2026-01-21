package org.dbear.plugin.api.model;

public final class ForeignKeyInfo {
    private final String fkName;
    private final String fkColumnName;
    private final String pkTableName;
    private final String pkColumnName;
    private final int keySeq;
    private final String updateRule;
    private final String deleteRule;

    private ForeignKeyInfo(Builder builder) {
        this.fkName = builder.fkName;
        this.fkColumnName = builder.fkColumnName;
        this.pkTableName = builder.pkTableName;
        this.pkColumnName = builder.pkColumnName;
        this.keySeq = builder.keySeq;
        this.updateRule = builder.updateRule;
        this.deleteRule = builder.deleteRule;
    }

    public static Builder builder() { return new Builder(); }

    public String getFkName() { return fkName; }
    public String getFkColumnName() { return fkColumnName; }
    public String getPkTableName() { return pkTableName; }
    public String getPkColumnName() { return pkColumnName; }
    public int getKeySeq() { return keySeq; }
    public String getUpdateRule() { return updateRule; }
    public String getDeleteRule() { return deleteRule; }

    public static final class Builder {
        private String fkName;
        private String fkColumnName;
        private String pkTableName;
        private String pkColumnName;
        private int keySeq;
        private String updateRule;
        private String deleteRule;

        public Builder fkName(String fkName) { this.fkName = fkName; return this; }
        public Builder fkColumnName(String fkColumnName) { this.fkColumnName = fkColumnName; return this; }
        public Builder pkTableName(String pkTableName) { this.pkTableName = pkTableName; return this; }
        public Builder pkColumnName(String pkColumnName) { this.pkColumnName = pkColumnName; return this; }
        public Builder keySeq(int keySeq) { this.keySeq = keySeq; return this; }
        public Builder updateRule(String updateRule) { this.updateRule = updateRule; return this; }
        public Builder deleteRule(String deleteRule) { this.deleteRule = deleteRule; return this; }
        public ForeignKeyInfo build() { return new ForeignKeyInfo(this); }
    }
}
