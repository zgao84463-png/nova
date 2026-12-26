package com.shortdrama.config;

import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

public class DemoRoutingDataSource extends AbstractRoutingDataSource {
    private final java.util.List<com.zaxxer.hikari.HikariDataSource> sitePools=new java.util.ArrayList<>();
    public void own(com.zaxxer.hikari.HikariDataSource pool){sitePools.add(pool);}
    @javax.annotation.PreDestroy public void close(){for(com.zaxxer.hikari.HikariDataSource pool:sitePools)pool.close();}
    @Override protected Object determineCurrentLookupKey(){return DemoDataSourceContext.isDemo()?"demo":SiteWorkspaceContext.primary()?"production":"site:"+SiteWorkspaceContext.current();}
}
