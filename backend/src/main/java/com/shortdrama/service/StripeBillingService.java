package com.shortdrama.service;
import java.util.Map;
public interface StripeBillingService {
    boolean available();
    String publishableKey();
    Map<String,Object> settings();
    void saveSettings(String defaultType,boolean enabled);
    String checkoutType(Map<String,Object> product);
    Map<String,Object> checkout(Map<String,Object> order);
    void reconcile(Map<String,Object> order);
    void reconcileInvoice(String invoiceId);
    void expire(Map<String,Object> order);
    void webhook(byte[] payload,String signature);
    void verify(byte[] payload,String signature);
    Map<String,Object> subscriptions(String subject,int page,int size,String query,String status);
    void cancelSubscription(String subject,String id);
}
