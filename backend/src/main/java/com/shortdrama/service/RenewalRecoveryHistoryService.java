package com.shortdrama.service;

import java.util.List;
import java.util.Map;

/** Explicit administrator backfill; querying never enqueues or charges an invoice. */
public interface RenewalRecoveryHistoryService {
    Map<String,Object> search(Map<String,String> filters);
    Map<String,Object> selection(Map<String,String> filters);
    Map<String,Object> enqueue(String environment, List<Long> failureIds, String administrator);
}
