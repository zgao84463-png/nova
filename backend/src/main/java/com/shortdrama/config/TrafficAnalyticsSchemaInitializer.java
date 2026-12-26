package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 分析查询增量索引：仅处理短剧表，保留所有原始数据；重复启动不重复建索引。 */
@Component
@Order(35)
public class TrafficAnalyticsSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public TrafficAnalyticsSchemaInitializer(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Override public void run(String... args) {
        add("nova_ad_visit","idx_ad_visit_time","created_at");
        add("nova_ad_event","idx_ad_event_time","created_at");
        add("nova_payment_order","idx_payment_created","created_at");
        add("nova_payment_order","idx_payment_paid","paid_at,status");
    }
    /** 表与列是内部常量；MySQL 5.7 使用在线添加二级索引，避免长时间阻塞写入。 */
    private void add(String table,String name,String columns) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name=? AND index_name=?",Integer.class,table,name)==0)
            jdbc.execute("ALTER TABLE "+table+" ADD INDEX "+name+" ("+columns+"), ALGORITHM=INPLACE, LOCK=NONE");
    }
}
