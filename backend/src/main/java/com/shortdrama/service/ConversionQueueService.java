package com.shortdrama.service;

import java.util.*;

public interface ConversionQueueService {
    List<Long> due();
    Map<String,Object> health();
}
