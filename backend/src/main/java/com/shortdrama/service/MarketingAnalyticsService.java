package com.shortdrama.service;

import java.util.Map;

/** 投放消耗、账户创建日批次及真实回款的独立统计契约。null scope 仅由管理员控制器传入。 */
public interface MarketingAnalyticsService {
    Map<String,Object> options(Long scope);
    Map<String,Object> report(Map<String,String> query, Long scope);
    Map<String,Object> page(Map<String,String> query, Long scope, String session);
    Map<String,Object> roiSummary(Map<String,String> query, Long scope);
    String exportRoiSummary(Map<String,String> query, Long scope);
    Map<String,Object> saveSpend(Map<String,Object> value, Long scope);
    Map<String,Object> returns(Map<String,String> query, Long scope);
    Map<String,Object> payments(Map<String,String> query);
    Map<String,Object> paymentCustomers(Map<String,String> query);
    Map<String,Object> heatmap(Map<String,String> query, Long scope);
    Map<String,Object> renewalInsights(Map<String,String> query);
    Map<String,Object> settings();
    void saveSettings(Map<String,Object> value);
    String export(Map<String,String> query, Long scope);
    void captureUser(String subject);
    void captureVisit(String subject, String visitId);
    void mergeSubject(String source, String target);
    void initializeHistory();
}
