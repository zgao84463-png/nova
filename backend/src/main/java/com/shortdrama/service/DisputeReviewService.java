package com.shortdrama.service;

import java.util.Map;
public interface DisputeReviewService {
    Map<String,Object> list(Map<String,String> filters,boolean admin);
    Map<String,Object> detail(String key,boolean admin);
    Map<String,Object> access();
    Map<String,Object> configure(boolean enable);
    boolean synchronize();
    String login(String name,String password);
    void authorize(String token);
    void logout(String token);
}
