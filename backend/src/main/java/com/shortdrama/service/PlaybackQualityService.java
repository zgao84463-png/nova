package com.shortdrama.service;

import java.util.Map;

public interface PlaybackQualityService {
    void start(String visit, Map<String,Object> link, String ua, String country);
    void record(PlaybackStartup report);
    Map<String,Object> report(Map<String,String> filters);
    Map<String,Object> funnel(Map<String,String> filters, RevenueAccess revenue);
    Map<String,Object> alerts();
    void check();
}
