package com.shortdrama;

import com.shortdrama.config.*;
import com.shortdrama.service.impl.RenewalRecoveryServiceImpl;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyRecoveryScheduleTest {
    @Test void onceAtFourBeijingWithoutStartupPoll() throws Exception {
        Scheduled s=RenewalRecoveryServiceImpl.class.getMethod("tick").getAnnotation(Scheduled.class);
        assertEquals(-1L,s.fixedDelay());
        assertEquals(-1L,s.initialDelay());
        assertEquals("Asia/Shanghai",s.zone());
        CronExpression cron=CronExpression.parse(s.cron());
        ZonedDateTime at=ZonedDateTime.of(2026,12,23,4,0,0,0,ZoneId.of(s.zone()));
        assertEquals(at,cron.next(at.minusHours(5)));
        assertEquals(at.plusDays(1),cron.next(at));
    }

    @Test void failedHeadDoesNotStarveLaterInvoices() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        StripeProperties config=mock(StripeProperties.class);
        BillingProperties billing=mock(BillingProperties.class);
        when(config.configured()).thenReturn(true);
        when(config.mode()).thenReturn("stripe_test");
        when(config.isTest()).thenReturn(true);
        when(billing.getMode()).thenReturn("stripe_test");
        when(db.queryForObject(anyString(),eq(Integer.class),eq("test"))).thenReturn(1);
        List<String> ids=new ArrayList<>();
        for(int i=0;i<14;i++)ids.add("in_"+i);
        when(db.queryForList(endsWith("ORDER BY next_at,invoice_id"),eq(String.class),eq("test"),any(LocalDateTime.class))).thenReturn(ids);
        List<String> seen=new ArrayList<>();
        RenewalRecoveryServiceImpl worker=new RenewalRecoveryServiceImpl(db,null,config,billing,null,null,true){
            @Override public void process(String id) {
                seen.add(id);
                if(seen.size()<=10)throw new IllegalStateException();
            }
        };
        worker.tick();
        assertEquals(ids,seen);
    }
}
