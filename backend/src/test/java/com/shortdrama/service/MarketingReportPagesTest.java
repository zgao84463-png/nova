package com.shortdrama.service;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MarketingReportPagesTest {
    @Test void expiryInvalidationAndMemoryLimitAreIndependentOfAccessFrequency(){
        AtomicLong now=new AtomicLong();
        MarketingReportPages cache=new MarketingReportPages(now::get);
        List<Object> key=Arrays.asList("site","scope");
        List<Map<String,Object>> rows=Collections.nCopies(6200,Collections.emptyMap());
        long gen=cache.generation();
        String first=(String)cache.remember(gen,key,rows,new HashMap<>(),1,10).get("snapshot");
        assertNull(cache.find(first,Arrays.asList("other","scope"),2,10));
        assertNotNull(cache.find(first,key,2,10));
        String next=(String)cache.remember(gen,key,rows,new HashMap<>(),1,10).get("snapshot");
        assertNull(cache.find(first,key,1,10));
        now.set(TimeUnit.SECONDS.toNanos(59));
        assertNotNull(cache.find(next,key,1,10));
        now.set(TimeUnit.SECONDS.toNanos(60));
        assertNull(cache.find(next,key,1,10));
        cache.invalidate();
        assertFalse(cache.remember(gen,key,rows,new HashMap<>(),1,10).containsKey("snapshot"));
    }
}
