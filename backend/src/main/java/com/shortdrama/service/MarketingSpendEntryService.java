package com.shortdrama.service;

import java.util.Map;

/** 累计账户消耗和剧集账本的事务性批量录入。 */
public interface MarketingSpendEntryService {
    Map<String,Object> entry(Map<String,String> query, Long scope);
    Map<String,Object> save(Map<String,Object> value, Long scope);
    void hideAccount(Map<String,String> query, Long scope);
}
