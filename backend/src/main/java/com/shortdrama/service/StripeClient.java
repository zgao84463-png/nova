package com.shortdrama.service;
import java.util.Map;
public interface StripeClient {
    Map<String,Object> request(String method,String path,Map<String,String> values,String idempotencyKey);
}
