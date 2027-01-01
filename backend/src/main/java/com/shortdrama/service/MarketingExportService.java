package com.shortdrama.service;

import java.util.*;

public interface MarketingExportService {
    Map<String,Object> submit(String session, MarketingScope scope, String kind, Map<String,String> query);
    List<Map<String,Object>> list(String session, MarketingScope scope);
    byte[] download(String session, MarketingScope scope, String id);
}
