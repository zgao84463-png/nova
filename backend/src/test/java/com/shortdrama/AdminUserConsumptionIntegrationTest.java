package com.shortdrama;

import com.shortdrama.service.*;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false","app.stripe.recovery-worker-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminUserConsumptionIntegrationTest {
    @Autowired AdminUserService users;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @MockBean StripeClient stripe;
    String subject,sub,invoice;
    LocalDateTime time=LocalDateTime.of(2026,11,20,12,0);
    String id(){return UUID.randomUUID().toString().replace("-","");}
    @BeforeEach void setup(){subject="consumption-"+id();sub="sub_"+id();invoice="in_"+id();jdbc.update("INSERT INTO nova_user(subject,display_name) VALUES (?,?)",subject,"Consumption fixture");}
    String order(String owner,String charge,String status,int amount){String id=id();jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,charge_type,created_at,expires_at,paid_at) VALUES (?,?,?,'fixture','Weekly','TIME',?,'USD',0,168,'stripe',?,?,?,?,?)",id,owner,id(),amount,status,charge,time,time.plusYears(20),"PAID".equals(status)?time.plusMinutes(1):null);return id;}
    void failure(String original,int minute,String code){jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,reason,advice,invoice_id,subscription_id,amount_minor,currency,happened_at,created_at) VALUES (?,?,?,'live','STRIPE','RENEWAL','invoice.payment_failed','card_declined',?,'Failure fixture','',?,?,999,'usd',?,?)",id(),original,subject,code,invoice,sub,time.plusMinutes(minute),time.plusMinutes(minute));}
    Map<String,Object> report(String type,int page,int size){return users.consumptionPage(subject,type,page,size,RevenueAccess.ADMIN);}
    @SuppressWarnings("unchecked") List<Map<String,Object>> rows(Map<String,Object> report){return (List<Map<String,Object>>)report.get("items");}
    long total(Map<String,Object> report){return ((Number)report.get("total")).longValue();}
    @Test void includesFailedRenewalsWithoutOrdersAndKeepsLatestAttempt(){String original=order(subject,"INITIAL","PAID",499);failure(original,2,"insufficient_funds");failure(original,3,"generic_decline");Map<String,Object> r=report("ALL",1,20);assertEquals(2,total(r));Map<String,Object> f=rows(r).get(0);assertEquals("RENEWAL",f.get("charge_type"));assertEquals("FAILED",f.get("status"));assertEquals("generic_decline",f.get("decline_code"));assertEquals(time.plusMinutes(2)+":00Z",f.get("created_at"));assertEquals(time.plusMinutes(3)+":00Z",f.get("failed_at"));assertEquals(1,total(report("INITIAL",1,20)));assertEquals(1,total(report("RENEWAL",1,20)));}
    @Test void recoveredInvoiceAppearsOnceWithActualPaidAmount(){String original=order(subject,"INITIAL","PAID",499);failure(original,2,"insufficient_funds");String paid=order(subject,"RENEWAL","PAID",550);jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_cycle',?,?)",invoice,sub,paid,time.plusDays(7),time);Map<String,Object> r=report("RENEWAL",1,20);assertEquals(1,total(r));Map<String,Object> row=rows(r).get(0);assertEquals(paid,row.get("order_id"));assertEquals("PAID",row.get("status"));assertEquals(550,((Number)row.get("amount_minor")).intValue());assertNull(row.get("failed_at"));}
    @Test void separatesUsersAndSupportsStablePagination(){order(subject,"INITIAL","PAID",499);order("other-"+id(),"INITIAL","PAID",999);order(subject,"RENEWAL","PAID",999);Map<String,Object> first=report("ALL",1,1),last=report("ALL",999,1);assertEquals(2,total(first));assertEquals(2,((Number)last.get("page")).intValue());assertNotEquals(rows(first).get(0).get("record_id"),rows(last).get(0).get("record_id"));}
    @Test void expiredCheckoutAndSandboxStayExplicit(){String o=order(subject,"INITIAL","PENDING",999);jdbc.update("UPDATE nova_payment_order SET expires_at=?,mode='stripe_test' WHERE id=?",time,o);Map<String,Object> row=rows(report("ALL",1,20)).get(0);assertEquals("EXPIRED",row.get("status"));assertEquals("stripe_test",row.get("mode"));assertNull(row.get("paid_at"));}
    @Test void initialFailureDoesNotBecomeARenewal(){String o=order(subject,"INITIAL","PENDING",999);failure(o,2,"generic_decline");jdbc.update("UPDATE nova_payment_failure SET stage='CHECKOUT',invoice_id='' WHERE order_id=?",o);Map<String,Object> r=report("ALL",1,20);assertEquals(1,total(r));assertEquals("INITIAL",rows(r).get(0).get("charge_type"));assertEquals("FAILED",rows(r).get(0).get("status"));assertEquals(0,total(report("RENEWAL",1,20)));}
    @Test void subscriptionStateAndCancelFlagAreVisible(){String o=order(subject,"INITIAL","PAID",999);failure(o,2,"authentication_required");jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,period_end,updated_at) VALUES (?,?,?,'cus_fixture','live','past_due',TRUE,?,?)",sub,o,subject,time.plusDays(7),time);Map<String,Object> row=rows(report("RENEWAL",1,20)).get(0);assertEquals("past_due",row.get("subscription_status"));assertEquals(Boolean.TRUE,row.get("cancel_at_period_end"));}
    @Test void validatesFiltersAndUser(){assertThrows(ResponseStatusException.class,()->report("INVALID",1,20));assertThrows(ResponseStatusException.class,()->report("ALL",0,20));assertThrows(ResponseStatusException.class,()->report("ALL",1,1000));assertThrows(ResponseStatusException.class,()->users.consumptionPage("missing-"+id(),"ALL",1,20,RevenueAccess.ADMIN));}
    @Test void onlyAdministratorCanReadPaymentHistory() throws Exception {String path="/api/admin/users/"+subject+"/consumption-page";mvc.perform(get(path)).andExpect(status().isForbidden());mvc.perform(get(path).with(oidcLogin())).andExpect(status().isForbidden());MockHttpSession op=new MockHttpSession();op.setAttribute("NOVA_OPERATOR_ID",1L);mvc.perform(get(path).session(op)).andExpect(status().isForbidden());MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));}
}
