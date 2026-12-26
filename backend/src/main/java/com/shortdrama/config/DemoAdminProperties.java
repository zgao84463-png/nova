package com.shortdrama.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.demo-admin")
public class DemoAdminProperties {
    private boolean enabled = true, initializeOnStartup = false, refreshOnStartup = false;
    private String schema = "t450_demo", sourceSchema = "";
    public boolean isEnabled(){return enabled;}
    public void setEnabled(boolean value){enabled=value;}
    public boolean isInitializeOnStartup(){return initializeOnStartup;}
    public void setInitializeOnStartup(boolean value){initializeOnStartup=value;}
    public boolean isRefreshOnStartup(){return refreshOnStartup;}
    public void setRefreshOnStartup(boolean value){refreshOnStartup=value;}
    public String getSchema(){return schema;}
    public void setSchema(String value){schema=value;}
    public String getSourceSchema(){return sourceSchema;}
    public void setSourceSchema(String value){sourceSchema=value;}
    public void validate(){
        identifier(schema); identifier(sourceSchema);
        if(schema.equalsIgnoreCase(sourceSchema))throw new IllegalArgumentException("Demo schema must differ from source schema");
        if(java.util.Arrays.asList("mysql","sys","information_schema","performance_schema").contains(schema.toLowerCase(java.util.Locale.ROOT)))throw new IllegalArgumentException("System schemas cannot be demo targets");
    }
    public static String identifier(String value){
        if(value==null||!value.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))throw new IllegalArgumentException("Invalid schema/table identifier");
        return "`"+value+"`";
    }
}
