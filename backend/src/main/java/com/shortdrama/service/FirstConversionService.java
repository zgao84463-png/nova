package com.shortdrama.service;

import java.util.Map;

/** 注册按账号去重，主动付款按业务日去重。历史键前缀保留，以免重复投递。 */
public interface FirstConversionService {
    String FACEBOOK_PURCHASE_PREFIX = "facebook-purchase:";
    String reserve(String subject, String name, String mode, String candidate);
    String checkoutEvent(String subject, String mode, long link, String day);
    String dailyPurchaseKey(Map<String,Object> order);
    boolean allows(Map<String,Object> event);
    void initializeHistory();
}
