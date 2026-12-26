package com.shortdrama.service;

import java.util.Map;

/** Diagnostics only: never changes an order, balance, subscription or entitlement. */
public interface PaymentFailureService {
    void webhook(Map<String,Object> verifiedEvent);
    void apiFailure(String method,String path,Map<String,String> values,StripeFailureException error);
    void requestFailure(Throwable error);
    void clientFailure(String subject,String orderId,ClientReport report);
    Map<String,Object> search(Map<String,String> filters);
    class ClientReport { public String attemptId,stage,code,declineCode,type,message; }
}
