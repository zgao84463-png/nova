package com.shortdrama.service;

import java.util.Map;

public interface StripeMonitorService {
    Map<String,Object> site(String from, String to, String currency);
    Map<String,Object> account(String profile);
}
