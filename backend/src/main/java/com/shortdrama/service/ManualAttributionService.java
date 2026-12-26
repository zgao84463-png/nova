package com.shortdrama.service;

import java.util.Map;
public interface ManualAttributionService {
    Map<String,Object> preview(String subject);
    Map<String,Object> assign(String subject,long operatorId,int dramaId,int expectedOrders,String reason,String site);
    void rememberVisit(String subject,String visit);
}
