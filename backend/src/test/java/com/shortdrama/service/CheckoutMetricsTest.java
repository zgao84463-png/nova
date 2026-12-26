package com.shortdrama.service;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutMetricsTest {
    @Test void measuresStagePercentilesAndCapsAndExpiresEachWindow(){
        AtomicLong ms=new AtomicLong();
        CheckoutMetrics metrics=new CheckoutMetrics(()->TimeUnit.MILLISECONDS.toNanos(ms.get()));
        StripeClient stub=(method,path,values,key)->{ms.addAndGet(50);return Collections.emptyMap();};
        for(int i=0;i<600;i++){
            try(CheckoutMetrics.Attempt t=metrics.begin(stub,false)){
                t.request("GET","fixture",Collections.emptyMap(),null);
                t.request("GET","fixture",Collections.emptyMap(),null);
                t.commit(()->ms.addAndGet(7));
                if(i!=599)t.succeeded();
            }
        }
        Map<String,Object> stats=metrics.report(false);
        assertEquals(512,stats.get("count"));assertEquals(1L,stats.get("failed"));
        assertEquals(107L,((Map<?,?>)stats.get("total")).get("p95"));
        assertEquals(100L,((Map<?,?>)stats.get("provider")).get("p50"));
        assertEquals(7L,((Map<?,?>)stats.get("commit")).get("p95"));
        assertEquals(0,metrics.report(true).get("count"));
        ms.addAndGet(TimeUnit.MINUTES.toMillis(30));
        assertEquals(0,metrics.report(false).get("count"));
    }
}
