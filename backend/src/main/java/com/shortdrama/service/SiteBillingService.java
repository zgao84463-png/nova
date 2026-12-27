package com.shortdrama.service;

import java.util.*;

/** Administrator-selected plan catalog; accounts, payment settings and existing orders stay shared. */
public interface SiteBillingService {
    List<Map<String,Object>> sites();
    List<Map<String,Object>> products(String site);
    void save(String site,String key,BillingService.Product value);
    void create(String site,String key,BillingService.Product value);
    void edit(String site,String key,BillingService.Product value);
    void setEnabled(String site,String key,boolean enabled);
    void delete(String site,String key);
}
