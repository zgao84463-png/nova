package com.shortdrama.service;

import java.util.Map;

public interface StripeMonitorService {
    Map<String,Object> site(String from, String to, String currency);
    Map<String,Object> account(String profile, boolean preview);
    Map<String,Object> order(String id, Long failure);
    Map<String,Object> initial(String from, String to, String currency, boolean stripeOnly, int page, int size);
    Map<String,Object> records(String from, String to, String currency, String stage, String view,
                               String settlement, boolean stripeOnly, int page, int size);
    Map<String,Object> record(String profile, String ref);
}
