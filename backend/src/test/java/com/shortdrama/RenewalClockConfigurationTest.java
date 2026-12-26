package com.shortdrama;

import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.*;
import com.shortdrama.service.impl.StripeBillingServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RenewalClockConfigurationTest {
    @Test void productionPatchRetainsSpringCutoffInjection(){
        try(AnnotationConfigApplicationContext context=new AnnotationConfigApplicationContext()){
            TestPropertyValues.of("app.frontend-url=https://example.test","app.stripe.renewal-clock-start-epoch=1794042000",
                "app.stripe.renewal-clock-end-epoch=1796825000").applyTo(context);
            context.registerBean("stripeSchemaInitializer",Object.class,()->new Object());
            context.registerBean(JdbcTemplate.class,()->mock(JdbcTemplate.class));
            context.registerBean(StripeClient.class,()->mock(StripeClient.class));
            context.registerBean(org.springframework.transaction.PlatformTransactionManager.class,
                ()->mock(org.springframework.transaction.PlatformTransactionManager.class));
            context.registerBean(StripeProperties.class,()->new StripeProperties());
            context.registerBean(TrafficService.class,()->mock(TrafficService.class));
            context.registerBean(PaymentFailureService.class,()->mock(PaymentFailureService.class));
            context.registerBean(ObjectMapper.class,()->new ObjectMapper());
            context.register(com.shortdrama.service.CheckoutMetrics.class,StripeBillingServiceImpl.class);context.refresh();
            assertEquals(1794042000L,ReflectionTestUtils.getField(context.getBean(StripeBillingServiceImpl.class),"renewalClockStartEpoch"));
            assertEquals(1796825000L,ReflectionTestUtils.getField(context.getBean(StripeBillingServiceImpl.class),"renewalClockEndEpoch"));
        }
    }
}
