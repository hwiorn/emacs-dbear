package org.dbear.plugin.model;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;

public class Procedure {
    
    public enum ProcedureType {
        PROCEDURE,
        FUNCTION,
        AGGREGATE,
        WINDOW
    }
    
    private final String name;
    private final String schemaName;
    private final String catalogName;
    private ProcedureType procedureType = ProcedureType.PROCEDURE;
    private String returnType;
    private String language;
    private String source;
    private String description;
    private boolean deterministic;
    private String securityType;
    private List<ProcedureParameter> parameters = new ArrayList<>();
    private Map<String, Object> properties = new HashMap<>();
    
    public Procedure(String name, String schemaName, String catalogName) {
        this.name = name;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public ProcedureType getProcedureType() { return procedureType; }
    public void setProcedureType(ProcedureType procedureType) { this.procedureType = procedureType; }
    
    public String getReturnType() { return returnType; }
    public void setReturnType(String returnType) { this.returnType = returnType; }
    
    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }
    
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public boolean isDeterministic() { return deterministic; }
    public void setDeterministic(boolean deterministic) { this.deterministic = deterministic; }
    
    public String getSecurityType() { return securityType; }
    public void setSecurityType(String securityType) { this.securityType = securityType; }
    
    public List<ProcedureParameter> getParameters() { return parameters; }
    public void addParameter(ProcedureParameter parameter) { parameters.add(parameter); }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Procedure[" + name + " " + procedureType + "]";
    }
    
    public static class ProcedureParameter {
        public enum ParameterMode { IN, OUT, INOUT, RETURN }
        
        private final String name;
        private int ordinalPosition;
        private ParameterMode mode = ParameterMode.IN;
        private String dataType;
        private String defaultValue;
        
        public ProcedureParameter(String name) {
            this.name = name;
        }
        
        public String getName() { return name; }
        
        public int getOrdinalPosition() { return ordinalPosition; }
        public void setOrdinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; }
        
        public ParameterMode getMode() { return mode; }
        public void setMode(ParameterMode mode) { this.mode = mode; }
        
        public String getDataType() { return dataType; }
        public void setDataType(String dataType) { this.dataType = dataType; }
        
        public String getDefaultValue() { return defaultValue; }
        public void setDefaultValue(String defaultValue) { this.defaultValue = defaultValue; }
    }
}
