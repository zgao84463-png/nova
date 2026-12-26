package com.shortdrama.service;

import java.util.Map;

public interface WatchAnalyticsService {
    Map<String,Object> report(Map<String,String> filters);
    Map<String,Object> groups(Map<String,String> filters);
    Map<String,Object> sessions(Map<String,String> filters);
}
