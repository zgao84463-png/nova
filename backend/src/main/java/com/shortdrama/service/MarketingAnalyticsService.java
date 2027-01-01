package com.shortdrama.service;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/** 投放消耗、账户创建日批次及真实回款的独立统计契约。营销报表按已认证身份限制可见回款。 */
public interface MarketingAnalyticsService {
    Map<String,Object> options(Long scope);
    Map<String,Object> report(Map<String,String> query, MarketingScope scope);
    Map<String,Object> page(Map<String,String> query, MarketingScope scope, String session);
    Map<String,Object> roiSummary(Map<String,String> query, MarketingScope scope);
    /** 投流分组按剧集账本核对，scope 非空时只读该投手的消耗和主动回款。 */
    Map<Integer,Map<String,Object>> dramaRoi(Set<Integer> dramaIds, LocalDate from, LocalDate to, String currency, Long scope, RevenueAccess revenue);
    String exportRoiSummary(Map<String,String> query, MarketingScope scope);
    Map<String,Object> saveSpend(Map<String,Object> value, MarketingScope scope);
    Map<String,Object> recordSpend(Map<String,Object> value, Long operatorId);
    Map<String,Object> returns(Map<String,String> query, MarketingScope scope);
    Map<String,Object> payments(Map<String,String> query, MarketingScope scope);
    Map<String,Object> paymentCustomers(Map<String,String> query, MarketingScope scope);
    Map<String,Object> heatmap(Map<String,String> query, MarketingScope scope);
    Map<String,Object> renewalInsights(Map<String,String> query);
    Map<String,Object> settings();
    void saveSettings(Map<String,Object> value);
    String export(Map<String,String> query, MarketingScope scope);
    void captureUser(String subject);
    void captureVisit(String subject, String visitId);
    void mergeSubject(String source, String target);
    void initializeHistory();
}
