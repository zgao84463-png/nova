package com.shortdrama.service;

import java.util.Map;

public interface PosterService {
    /** Prepare only from homepage metadata. Other catalog views reuse published entries. */
    Map<String,String> variants(String source, boolean prepare);
}
