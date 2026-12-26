package com.shortdrama.config;

import java.util.*;
import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.*;
import org.springframework.context.annotation.*;

@Configuration
@EnableConfigurationProperties({DataSourceProperties.class,DemoAdminProperties.class})
public class DemoDataSourceConfiguration {
    @Bean(name="productionDataSource")
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource productionDataSource(DataSourceProperties properties){
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }
    @Bean(name="demoDataSource")
    public DataSource demoDataSource(DataSourceProperties source,DemoAdminProperties demo){
        String url=source.determineUrl();
        // Deliberately accept only an ordinary single-host MySQL URL; never guess a database.
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("^(jdbc:mysql://[^/]+/)([A-Za-z][A-Za-z0-9_]*)(\\?.*)?$").matcher(url);
        if(!m.matches())throw new IllegalArgumentException("Demo requires a single-schema MySQL URL");
        if(demo.getSourceSchema().isEmpty())demo.setSourceSchema(m.group(2));
        demo.validate();
        if(demo.getSchema().equalsIgnoreCase(m.group(2)))throw new IllegalArgumentException("Demo cannot replace the default database");
        HikariDataSource pool=new HikariDataSource();
        pool.setJdbcUrl(m.group(1)+demo.getSchema()+(m.group(3)==null?"":m.group(3)));
        pool.setUsername(source.determineUsername());pool.setPassword(source.determinePassword());
        pool.setMaximumPoolSize(5);pool.setMinimumIdle(0);pool.setInitializationFailTimeout(-1);
        pool.setPoolName("demo-admin");
        return pool;
    }
    @Bean @Primary
    public DataSource dataSource(@Qualifier("productionDataSource") DataSource production,@Qualifier("demoDataSource") DataSource demo){
        DemoRoutingDataSource routing=new DemoRoutingDataSource();Map<Object,Object> targets=new HashMap<>();
        targets.put("production",production);targets.put("demo",demo);
        String url=((HikariDataSource)production).getJdbcUrl();
        java.util.regex.Matcher match=java.util.regex.Pattern.compile("^(jdbc:mysql://[^/]+/)([A-Za-z][A-Za-z0-9_]*)(\\?.*)?$").matcher(url);
        if(!match.matches())throw new IllegalArgumentException("Websites require a single-schema MySQL URL");
        for(Map.Entry<String,String> site:SiteWorkspaceContext.databases().entrySet()) {
            if(site.getValue().equalsIgnoreCase(match.group(2))||site.getValue().equalsIgnoreCase(((HikariDataSource)demo).getJdbcUrl().split("/",4)[3].split("\\?",2)[0]))throw new IllegalArgumentException("Website database must be independent");
            HikariDataSource pool=new HikariDataSource();pool.setJdbcUrl(match.group(1)+site.getValue()+(match.group(3)==null?"":match.group(3)));
            pool.setUsername(((HikariDataSource)production).getUsername());pool.setPassword(((HikariDataSource)production).getPassword());
            pool.setMaximumPoolSize(8);pool.setMinimumIdle(0);pool.setPoolName("website-"+site.getKey());targets.put("site:"+site.getKey(),pool);routing.own(pool);
        }
        routing.setTargetDataSources(targets);routing.setDefaultTargetDataSource(production);routing.setLenientFallback(false);
        return routing;
    }
}
