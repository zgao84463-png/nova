package com.shortdrama.service;

import java.util.*;

/** BillingService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface BillingService {
    default Map<String,Object> products() { return products(null); }
    Map<String,Object> products(String subject);

    Map<String, Object> account(String subject);

    Map<String, Object> pricing(int dramaId);

    boolean canWatch(String subject, int dramaId, int episode);

    void requireWatch(String subject, int dramaId, int episode);

    Map<String, Object> unlock(String subject, int dramaId, int episode);

    Map<String, Object> batchQuote(String subject, int dramaId, List<Integer> episodes);

    Map<String, Object> unlockBatch(String subject, int dramaId, List<Integer> episodes, Long expectedCost, Integer expectedCoinPrice);

    Map<String, Object> createOrder(String subject, String productId, String requestKey);

    Map<String, Object> order(String subject, String id);

    Map<String, Object> mockPay(String subject, String id);

    Map<String, Object> pay(String subject, String id);

    Map<String, Object> checkout(String subject, String id);

    void cancel(String subject, String id);

    Map<String, Object> history(String subject);

    Map<String, Object> adminOrders(int page, String query, int size);

    void createProduct(String id,Product value);

    void saveProduct(String id, Product value);

    void deleteProduct(String id);

    void savePricing(int dramaId, int freeEpisodes, int coinPrice);

    List<Map<String, Object>> adminProducts();

    public static class Product {
        public static boolean validCycle(String unit,int count) {
            int max="day".equals(unit)?365:"week".equals(unit)?52:"month".equals(unit)?12:"year".equals(unit)?1:0;
            return count>=1 && count<=max;
        }
        public String priceDisplayMode;
        public String priceDisplayStyle;
        public Integer firstRenewalDays,secondRenewalDays;
        public Integer initialPriceMinor;
        public Integer displayPriceMinor; public String displayPriceUnit="";
        public String checkoutType="DEFAULT",billingInterval="week"; public int intervalCount=1;
        public String title,kind,displayStage="AUTO"; public int priceMinor,coins,bonusCoins,durationHours,sortOrder; public boolean enabled=true,offerOnly;
    }
}
