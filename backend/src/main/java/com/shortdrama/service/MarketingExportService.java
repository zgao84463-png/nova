package com.shortdrama.service;

import java.util.*;

public interface MarketingExportService {
    Map<String,Object> submit(String session, Long owner, String kind, Map<String,String> query);
    List<Map<String,Object>> list(String session, Long owner);
    byte[] download(String session, Long owner, String id);
}
