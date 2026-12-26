package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.*;
import java.time.*;
import java.util.*;
import javax.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证游客激活与购买权限、邮箱会话与历史权益认领；真实 MySQL 事务回滚，不连接支付平台。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.billing.mock-conversions-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class GuestEmailAccountIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired BillingService billing;@Autowired TrafficService traffic;
    @Autowired AdminCatalogService catalog;private int drama;
    @Autowired org.springframework.web.context.WebApplicationContext context;
    private Guest legacyGuest;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    // The checkout controller suspends the outer transaction. Its independent identity lock
    // needs a committed token, created before this test takes any other locks.
    @BeforeEach void catalogFixture(org.junit.jupiter.api.TestInfo info){
        if(info.getTestMethod().get().getName().equals("guestCannotPurchaseOrAccessFinancialEndpointsEvenWithLegacyWallet")){
            Guest g=new Guest();g.session=new MockHttpSession();
            g.subject="guest:"+UUID.randomUUID();
            String token=com.shortdrama.utils.TrafficValues.uuid()+com.shortdrama.utils.TrafficValues.uuid();
            g.cookie=new Cookie(AccountIdentityService.COOKIE,token);
            org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.execute(status->{
                jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,status,account_kind) VALUES (?,'Guest','','','ACTIVE','GUEST')",g.subject);
                jdbc.update("INSERT INTO nova_guest_identity(token_hash,subject,expires_at) VALUES (?,?,UTC_TIMESTAMP()+INTERVAL 1 DAY)",ConversionPayloadBuilder.hash(token),g.subject);
                return null;
            });
            legacyGuest=g;
        }
        // Rate-limit transactions intentionally outlive test rollbacks; isolate each browser IP.
        String address="guest-test-"+UUID.randomUUID();
        mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
            .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
            .defaultRequest(get("/").with(request->{request.setRemoteAddr(address);return request;})).build();
        // The sandbox catalog may have archived these legacy offers. Roll back with each test.
        jdbc.update("UPDATE nova_billing_product SET enabled=TRUE,deleted=FALSE WHERE id IN ('coins-500','pass-week')");
        drama=TestCatalogFixture.create(catalog,jdbc,"guest-fixture-"+UUID.randomUUID(),"Guest test");
    }
    @org.springframework.test.context.transaction.AfterTransaction
    public void removeCommittedGuest(){
        if(legacyGuest==null)return;
        jdbc.update("DELETE FROM nova_guest_identity WHERE subject=? AND token_hash=?",legacyGuest.subject,ConversionPayloadBuilder.hash(legacyGuest.cookie.getValue()));
        jdbc.update("DELETE FROM nova_user WHERE subject=? AND account_kind='GUEST'",legacyGuest.subject);
    }
    private static final String PASSWORD="Account-test-password-42";
    private class Guest {MockHttpSession session;Cookie cookie;String subject;}
    private Guest guest() throws Exception {
        MvcResult r=mvc.perform(get("/api/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.data.guest").value(true)).andReturn();
        Guest g=new Guest();g.session=(MockHttpSession)r.getRequest().getSession();String token=(String)g.session.getAttribute(AccountIdentityService.COOKIE);g.cookie=new Cookie(AccountIdentityService.COOKIE,token);
        g.subject=jdbc.queryForObject("SELECT subject FROM nova_guest_identity WHERE token_hash=?",String.class,ConversionPayloadBuilder.hash(token));return g;
    }
    private String email(){return "account-"+UUID.randomUUID()+"@example.test";}
    private String credentials(String email) throws Exception {return json.writeValueAsString(Collections.singletonMap("email",email));}
    private String credentials(String email,String password) throws Exception {Map<String,String> v=new LinkedHashMap<>();v.put("email",email);v.put("password",password);return json.writeValueAsString(v);}
    private String order(Guest g,String product) throws Exception {
        // 未登录时仅创建历史游客订单测试夹具，模拟关闭游客购买前已经存在的数据。
        if(g.session.getAttribute("SPRING_SECURITY_CONTEXT")==null)
            return billing.createOrder(g.subject,product,UUID.randomUUID().toString()).get("id").toString();
        String r=mvc.perform(post("/api/billing/orders").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json")
            .content("{\"productId\":\""+product+"\",\"requestKey\":\""+UUID.randomUUID()+"\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();return json.readTree(r).path("data").path("id").asText();
    }
    private void pay(Guest g,String id) throws Exception {
        if(g.session.getAttribute("SPRING_SECURITY_CONTEXT")==null) { billing.mockPay(g.subject,id); return; }
        mvc.perform(post("/api/billing/orders/"+id+"/mock-pay").session(g.session).cookie(g.cookie).with(csrf())).andExpect(status().isOk());
    }
    private void register(Guest g,String email) throws Exception {mvc.perform(post("/api/auth/register").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content(credentials(email))).andExpect(status().isOk());}
    @Test void firstEmailSignInCreatesAccountKeepsHistoryAndRotatesSession() throws Exception {
        Guest g=guest();String email=email(),sessionId=g.session.getId();
        mvc.perform(put("/api/me/progress/"+drama).session(g.session).with(csrf()).contentType("application/json").content("{\"episode\":1,\"seconds\":17}")).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content(credentials(email.toUpperCase(Locale.ROOT))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.newAccount").value(true)).andExpect(jsonPath("$.data.authenticated").value(true))
            .andExpect(jsonPath("$.data.user.email").value(email)).andExpect(jsonPath("$.data.user.password_hash").doesNotExist());
        assertNotEquals(sessionId,g.session.getId());
        String hash=jdbc.queryForObject("SELECT password_hash FROM nova_email_account WHERE email=?",String.class,email);
        assertTrue(hash.startsWith("$2a$12$"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='REGISTER'",Integer.class,g.subject));
        mvc.perform(get("/api/auth/me").session(g.session)).andExpect(jsonPath("$.data.authenticated").value(true)).andExpect(jsonPath("$.data.user.accountKind").value("EMAIL"));
        mvc.perform(get("/api/me/progress").session(g.session)).andExpect(jsonPath("$.data[0].seconds").value(17));
        mvc.perform(post("/api/logout").session(g.session).with(csrf())).andExpect(status().isNoContent());
        Guest next=guest();mvc.perform(post("/api/auth/login").session(next.session).with(csrf()).contentType("application/json").content(credentials(email)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.newAccount").value(false));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_email_account WHERE email=?",Integer.class,email));
    }
    @Test void existingAccountNeedsOnlyEmailAndKeepsLegacyHashWhileInvalidRequestsAreRejected() throws Exception {
        Guest member=guest();String email=email();register(member,email);
        String legacyHash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode(PASSWORD);
        jdbc.update("UPDATE nova_email_account SET password_hash=? WHERE email=?",legacyHash,email);
        String hash=jdbc.queryForObject("SELECT password_hash FROM nova_email_account WHERE email=?",String.class,email);
        Guest returning=guest();mvc.perform(post("/api/auth/login").session(returning.session).with(csrf()).contentType("application/json").content(credentials(email,"ignored-legacy-password"))).andExpect(status().isOk()).andExpect(jsonPath("$.data.newAccount").value(false));
        assertEquals(hash,jdbc.queryForObject("SELECT password_hash FROM nova_email_account WHERE email=?",String.class,email));
        Guest other=guest();String newEmail=email();
        for(String invalid:Arrays.asList("", " ", "invalid-email"))
            mvc.perform(post("/api/auth/login").session(other.session).with(csrf()).contentType("application/json").content(credentials(invalid))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login").session(other.session).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login").session(other.session).contentType("application/json").content(credentials(newEmail))).andExpect(status().isForbidden());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_email_account WHERE email=?",Integer.class,newEmail));
        mvc.perform(get("/api/auth/me").session(other.session)).andExpect(jsonPath("$.data.authenticated").value(false));
    }
    @Test void guestPaywallUsesCookieIdentityRejectsForgedEventsAndKeepsCsrf() throws Exception {
        Guest g=guest();String body="{\"kind\":\"COINS\",\"requestKey\":\""+UUID.randomUUID()+"\",\"subject\":\"forged-user\",\"eventName\":\"Purchase\",\"value\":999}";
        mvc.perform(post("/api/traffic/paywall").session(g.session).cookie(g.cookie).contentType("application/json").content(body)).andExpect(status().isForbidden());
        for(int i=0;i<2;i++)mvc.perform(post("/api/traffic/paywall").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='COIN_PAYWALL'",Integer.class,g.subject));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject='forged-user'",Integer.class));
        mvc.perform(post("/api/traffic/paywall").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content("{\"kind\":\"Purchase\",\"requestKey\":\""+UUID.randomUUID()+"\"}")).andExpect(status().isBadRequest());
    }
    @Test void guestCannotPurchaseOrAccessFinancialEndpointsEvenWithLegacyWallet() throws Exception {
        Guest g=legacyGuest;String coins=order(g,"coins-500");pay(g,coins);pay(g,order(g,"pass-week"));
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,g.subject);
        // Both endpoints authenticate in a separate transaction. Run them before the
        // test's outer transaction takes the token lock for the remaining requests.
        for(String action:new String[]{"checkout","pay"})
            mvc.perform(post("/api/billing/orders/"+coins+"/"+action).session(g.session).cookie(g.cookie).with(csrf())).andExpect(status().isUnauthorized());
        for(String path:new String[]{"/account","/history","/orders/"+coins})
            mvc.perform(get("/api/billing"+path).session(g.session).cookie(g.cookie)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/billing/orders").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json")
            .content("{\"productId\":\"coins-500\",\"requestKey\":\""+UUID.randomUUID()+"\"}")).andExpect(status().isUnauthorized());
        for(String action:new String[]{"mock-pay","cancel"})
            mvc.perform(post("/api/billing/orders/"+coins+"/"+action).session(g.session).cookie(g.cookie).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/1/unlock").session(g.session).cookie(g.cookie).with(csrf())).andExpect(status().isUnauthorized());
        for(String action:new String[]{"batch-quote","batch-unlock"})
            mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/"+action).session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content("{\"episodes\":[1]}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/billing/orders").cookie(g.cookie).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,g.subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,g.subject));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name IN ('RECHARGE','SUBSCRIBE')",Integer.class,g.subject));
    }
    @Test void registrationWithOnlyEmailKeepsGuestPurchasesAndPersistsLogin() throws Exception {
        Guest g=guest();pay(g,order(g,"coins-500"));String email=email();register(g,email.toUpperCase(Locale.ROOT));
        String hash=jdbc.queryForObject("SELECT password_hash FROM nova_email_account WHERE email=?",String.class,email);assertTrue(hash.startsWith("$2a$12$"));assertNotEquals(PASSWORD,hash);
        mvc.perform(get("/api/auth/me").session(g.session)).andExpect(jsonPath("$.data.authenticated").value(true)).andExpect(jsonPath("$.data.user.email").value(email)).andExpect(jsonPath("$.data.user.accountKind").value("EMAIL"));
        mvc.perform(get("/api/billing/account").session(g.session)).andExpect(jsonPath("$.data.coins").value(500));
        mvc.perform(get("/api/billing/account").cookie(g.cookie)).andExpect(status().isUnauthorized());
        Guest another=guest();mvc.perform(post("/api/auth/register").session(another.session).with(csrf()).contentType("application/json").content(credentials(email,PASSWORD))).andExpect(status().isConflict());
    }
    @Test void verifiedGuestClaimKeepsOnlyMatchingSubscriptionWithOrderAndPreservesMemberSignup() throws Exception {
        Guest member=guest(),g=guest(),unrelated=guest();
        String email=email();register(member,email);
        String order=order(g,"pass-week"),other=order(unrelated,"pass-week");
        jdbc.update("UPDATE nova_payment_order SET mode='stripe',checkout_type='SUBSCRIPTION' WHERE id IN (?,?)",order,other);
        String id=UUID.randomUUID().toString(),otherId=UUID.randomUUID().toString();
        for(String sub:Arrays.asList(id,otherId))
            jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,updated_at) VALUES (?,?,?,'test-fixture','live','active',TRUE,UTC_TIMESTAMP(3))",
                sub,sub.equals(id)?order:other,g.subject);
        String registration=jdbc.queryForObject("SELECT event_id FROM nova_ad_first_conversion WHERE subject=? AND event_name='CompleteRegistration'",String.class,member.subject);
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) VALUES (?,'CompleteRegistration','live',?,UTC_TIMESTAMP(3)-INTERVAL 1 DAY)",g.subject,com.shortdrama.utils.TrafficValues.uuid());
        mvc.perform(post("/api/auth/login").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content(credentials(email))).andExpect(status().isOk());
        assertEquals(member.subject,jdbc.queryForObject("SELECT subject FROM nova_payment_order WHERE id=?",String.class,order));
        assertEquals(member.subject,jdbc.queryForObject("SELECT subject FROM nova_stripe_subscription WHERE id=? AND cancel_at_period_end=TRUE AND customer_id='test-fixture'",String.class,id));
        assertEquals(g.subject,jdbc.queryForObject("SELECT subject FROM nova_stripe_subscription WHERE id=?",String.class,otherId));
        assertEquals(registration,jdbc.queryForObject("SELECT event_id FROM nova_ad_first_conversion WHERE subject=? AND event_name='CompleteRegistration'",String.class,member.subject));
    }
    @Test void loginMergesWalletOrdersUnlocksProgressAndRemainingPassOnce() throws Exception {
        Guest member=guest();pay(member,order(member,"coins-500"));pay(member,order(member,"pass-week"));String email=email();register(member,email);
        Guest guest=guest();pay(guest,order(guest,"coins-500"));pay(guest,order(guest,"pass-week"));String pending=order(guest,"coins-500");
        mvc.perform(put("/api/me/favorites/"+drama).session(guest.session).with(csrf())).andExpect(status().isOk());
        mvc.perform(put("/api/me/progress/"+drama).session(guest.session).with(csrf()).contentType("application/json").content("{\"episode\":1,\"seconds\":25}")).andExpect(status().isOk());
        jdbc.update("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) VALUES (?,?,1,0,?)",guest.subject,drama,LocalDateTime.now(ZoneOffset.UTC));
        mvc.perform(post("/api/auth/login").session(guest.session).cookie(guest.cookie).with(csrf()).contentType("application/json").content(credentials(email))).andExpect(status().isOk());
        mvc.perform(get("/api/billing/account").session(guest.session)).andExpect(jsonPath("$.data.coins").value(1000)).andExpect(jsonPath("$.data.subscribed").value(true)).andExpect(jsonPath("$.data.unlocks[0].episode").value(1));
        mvc.perform(get("/api/me/progress").session(guest.session)).andExpect(jsonPath("$.data[0].seconds").value(25));
        mvc.perform(get("/api/me/favorites").session(guest.session)).andExpect(jsonPath("$.data[0]").value(drama));
        LocalDateTime until=jdbc.queryForObject("SELECT subscription_until FROM nova_wallet WHERE subject=?",LocalDateTime.class,member.subject);assertTrue(until.isAfter(LocalDateTime.now(ZoneOffset.UTC).plusDays(13)));
        pay(guest,pending);pay(guest,pending);
        mvc.perform(get("/api/billing/account").session(guest.session).cookie(guest.cookie)).andExpect(jsonPath("$.data.coins").value(1500));
        assertEquals(until,jdbc.queryForObject("SELECT subscription_until FROM nova_wallet WHERE subject=?",LocalDateTime.class,member.subject));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,guest.subject));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_first_conversion WHERE subject=?",Integer.class,guest.subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_first_conversion WHERE subject=? AND event_name='Purchase' AND channel='test'",Integer.class,member.subject));
        mvc.perform(get("/api/billing/orders/"+pending).cookie(guest.cookie)).andExpect(status().isUnauthorized());
    }
    @Test void invalidEmailDisabledUsersAndMissingCsrfAreRejected() throws Exception {
        Guest g=guest();String email=email();register(g,email);Guest other=guest();
        mvc.perform(post("/api/auth/login").session(other.session).with(csrf()).contentType("application/json").content(credentials("invalid-email"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login").session(other.session).contentType("application/json").content(credentials(email,PASSWORD))).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/register").session(other.session).with(csrf()).contentType("application/json").content(credentials("invalid-email",PASSWORD))).andExpect(status().isBadRequest());
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject=?",g.subject);
        mvc.perform(get("/api/billing/account").session(g.session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/login").session(other.session).with(csrf()).contentType("application/json").content(credentials(email))).andExpect(status().isForbidden());
    }
    @Test void guestPlaysFreeEpisodesAndPaidStreamStillRequiresEntitlement() throws Exception {
        Guest g=guest();mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream").cookie(g.cookie)).andExpect(status().isOk());
        billing.savePricing(drama,0,30);mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream").cookie(g.cookie)).andExpect(status().isUnauthorized());
        pay(g,order(g,"pass-week"));
        mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream").cookie(g.cookie)).andExpect(status().isUnauthorized());
        register(g,email());
        jdbc.update("UPDATE nova_wallet SET subscription_until=NULL WHERE subject=?",g.subject);
        pay(g,order(g,"coins-500"));mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/1/unlock").session(g.session).with(csrf())).andExpect(jsonPath("$.data.coins").value(470));
        mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream").session(g.session)).andExpect(status().isOk());
    }
    @Test void organicBehaviorRecordsByDefaultWithoutAdLinkOrPreference() throws Exception {
        Guest g=guest();mvc.perform(post("/api/traffic/view").session(g.session).with(csrf()).contentType("application/json").content("{\"dramaId\":"+drama+",\"episode\":1}")).andExpect(status().isOk());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=?",Integer.class,g.subject));
        mvc.perform(post("/api/traffic/visit").session(g.session).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isOk());
        mvc.perform(post("/api/traffic/view").session(g.session).with(csrf()).contentType("application/json").content("{\"dramaId\":"+drama+",\"episode\":1}")).andExpect(status().isOk());
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=?",Integer.class,g.subject));
        mvc.perform(post("/api/traffic/withdraw").session(g.session).with(csrf())).andExpect(status().isOk());
        mvc.perform(post("/api/traffic/view").session(g.session).with(csrf()).contentType("application/json").content("{\"dramaId\":"+drama+",\"episode\":1}")).andExpect(status().isOk());
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=?",Integer.class,g.subject));
    }
    /** 未登录入口归因在邮箱注册后保留；登录下单模拟付款不向平台发送。 */
    @Test void anonymousCampaignEntryKeepsAttributionAfterRegistrationAndPurchase() throws Exception {
        Guest g=guest();String name="guest-campaign-"+UUID.randomUUID();Map<String,Object> p=new LinkedHashMap<>();p.put("name",name);p.put("enabled",true);traffic.saveProduct(null,p);
        long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);
        Map<String,Object> link=new LinkedHashMap<>();link.put("name",name);link.put("productId",product);link.put("platform","facebook");link.put("dramaId",drama);link.put("episode",1);link.put("enabled",true);traffic.saveLink(null,link);
        String trafficId=jdbc.queryForObject("SELECT traffic_id FROM nova_ad_link WHERE name=?",String.class,name);
        mvc.perform(post("/api/traffic/visit").session(g.session).with(csrf()).contentType("application/json").content("{\"trafficId\":\""+trafficId+"\",\"params\":{\"campaign_id\":\"guest-campaign\"}}"))
            .andExpect(jsonPath("$.data.attributed").value(true));
        mvc.perform(post("/api/traffic/view").session(g.session).with(csrf()).contentType("application/json").content("{\"dramaId\":"+drama+",\"episode\":1}")).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json").content(credentials(email(),PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.newAccount").value(true));
        String order=order(g,"coins-500");pay(g,order);String visit=jdbc.queryForObject("SELECT visit_id FROM nova_ad_order WHERE order_id=?",String.class,order);
        assertEquals(visit,jdbc.queryForObject("SELECT visit_id FROM nova_ad_order WHERE order_id=?",String.class,order));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration' AND content_id='email'",Integer.class,g.subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase' AND mode='mock'",Integer.class,order));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.order_id=?",Integer.class,order));
    }
    @Test void expiredAndForgedGuestTokensCannotRestorePurchasedWallet() throws Exception {
        Guest g=guest();String order=order(g,"coins-500");pay(g,order);
        mvc.perform(get("/api/billing/orders/"+order).cookie(new Cookie(AccountIdentityService.COOKIE,String.join("",Collections.nCopies(64,"f"))))).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE nova_guest_identity SET expires_at=? WHERE subject=?",LocalDateTime.now(ZoneOffset.UTC).minusDays(1),g.subject);
        mvc.perform(get("/api/billing/account").cookie(g.cookie)).andExpect(status().isUnauthorized());
    }
    @Test void novaLegacyCheckoutCanUsePurchasesButCannotPayUntilSignedIn() throws Exception {
        Guest g=guest();
        mvc.perform(post("/api/billing/guest-checkout").session(g.session).cookie(g.cookie).with(csrf()))
            .andExpect(status().isUnauthorized());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND content_id='guest_checkout'",Integer.class,g.subject));
        jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'REGISTER','guest_checkout',UTC_TIMESTAMP())",g.subject);
        String paid=order(g,"coins-500");pay(g,paid);
        String pending=order(g,"pass-week");
        mvc.perform(get("/api/billing/account").cookie(g.cookie)).andExpect(status().isOk()).andExpect(jsonPath("$.data.coins").value(500));
        mvc.perform(get("/api/billing/orders/"+paid).cookie(g.cookie)).andExpect(jsonPath("$.data.status").value("PAID"));
        Map<String,String> payload=new HashMap<>();payload.put("productId","coins-500");payload.put("requestKey",UUID.randomUUID().toString());
        mvc.perform(post("/api/billing/orders").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(payload))).andExpect(status().isUnauthorized());
        for(String action:new String[]{"checkout","pay","mock-pay"})
            mvc.perform(post("/api/billing/orders/"+pending+"/"+action).session(g.session).cookie(g.cookie).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/traffic/checkout").session(g.session).cookie(g.cookie).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Collections.singletonMap("orderId",pending)))).andExpect(status().isUnauthorized());
        billing.savePricing(drama,0,30);
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/1/unlock").session(g.session).cookie(g.cookie).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.coins").value(470));
        mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream").cookie(g.cookie)).andExpect(status().isOk());
        assertEquals("PENDING",billing.order(g.subject,pending).get("status"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,g.subject));
        register(g,email());
        assertTrue(g.subject.startsWith("guest:"));
        String next=order(g,"coins-500");pay(g,next);
        assertEquals(970L,((Number)billing.account(g.subject).get("coins")).longValue());
    }
    @Test void glowsCheckoutRegistersTheGuestOnceAndRetainsOwnership() throws Exception {
        String site="glowsshort.com";
        String setting="APP_FRONTEND_ORIGINS";
        String previous=System.getProperty(setting);
        System.setProperty(setting,"https://glowsshort.com");
        org.springframework.test.web.servlet.request.RequestPostProcessor storefront=request->{
            request.setServerName(site);
            return request;
        };
        try {
            Guest guest=guest();
            mvc.perform(get("/api/billing/account").with(storefront).cookie(guest.cookie)).andExpect(status().isUnauthorized());
            mvc.perform(post("/api/billing/guest-checkout").with(storefront).session(guest.session).cookie(guest.cookie))
                .andExpect(status().isForbidden());
            String name=site+"-guest-"+UUID.randomUUID();
            Map<String,Object> product=new LinkedHashMap<>();product.put("name",name);product.put("enabled",true);traffic.saveProduct(null,product);
            long productId=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);
            Map<String,Object> link=new LinkedHashMap<>();link.put("name",name);link.put("productId",productId);link.put("platform","facebook");link.put("dramaId",drama);link.put("episode",1);link.put("enabled",true);traffic.saveLink(null,link);
            String trafficId=jdbc.queryForObject("SELECT traffic_id FROM nova_ad_link WHERE name=?",String.class,name);
            mvc.perform(post("/api/traffic/visit").with(storefront).session(guest.session).cookie(guest.cookie).with(csrf())
                .contentType("application/json").content("{\"trafficId\":\""+trafficId+"\"}")).andExpect(jsonPath("$.data.attributed").value(true));
            for(int attempt=0;attempt<2;attempt++)
                mvc.perform(post("/api/billing/guest-checkout").with(storefront).session(guest.session).cookie(guest.cookie).with(csrf()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.subject").value(guest.subject));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='REGISTER' AND content_id='guest_checkout'",Integer.class,guest.subject));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration' AND content_id='guest_checkout'",Integer.class,guest.subject));
            mvc.perform(get("/api/auth/me").with(storefront).cookie(guest.cookie)).andExpect(jsonPath("$.data.authenticated").value(false))
                .andExpect(jsonPath("$.data.checkoutGuest.subject").value(guest.subject));
            mvc.perform(get("/api/billing/account").with(storefront).cookie(guest.cookie)).andExpect(status().isOk());
            Guest other=guest();
            mvc.perform(get("/api/billing/account").with(storefront).cookie(other.cookie)).andExpect(status().isUnauthorized());
            String offer="guest-"+UUID.randomUUID().toString().substring(0,12);
            jdbc.update("INSERT INTO nova_billing_product(id,site_key,site_product_key,title,kind,price_minor,coins,duration_hours,enabled,offer_only,sort_order) VALUES (?,?,?,'Guest offer','COINS',499,500,0,TRUE,FALSE,1)",offer,site,offer);
            String body=mvc.perform(post("/api/billing/orders").with(storefront).session(guest.session).cookie(guest.cookie).with(csrf())
                .contentType("application/json").content("{\"productId\":\""+offer+"\",\"requestKey\":\""+UUID.randomUUID()+"\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String ownedOrder=json.readTree(body).path("data").path("id").asText();
            mvc.perform(get("/api/billing/orders/"+ownedOrder).with(storefront).cookie(guest.cookie)).andExpect(status().isOk());
            String key=UUID.randomUUID().toString();
            for(int retry=0;retry<2;retry++) {
                mvc.perform(post("/api/traffic/checkout").with(storefront).session(guest.session).cookie(guest.cookie).with(csrf())
                    .contentType("application/json").content("{\"orderId\":\""+ownedOrder+"\",\"requestKey\":\""+key+"\"}")).andExpect(status().isOk());
                mvc.perform(post("/api/billing/orders/"+ownedOrder+"/mock-pay").with(storefront).session(guest.session).cookie(guest.cookie).with(csrf()))
                    .andExpect(status().isOk());
            }
            mvc.perform(get("/api/billing/account").with(storefront).cookie(guest.cookie)).andExpect(jsonPath("$.data.coins").value(500));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='InitiateCheckout'",Integer.class,ownedOrder));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase' AND mode='mock'",Integer.class,ownedOrder));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.order_id=?",Integer.class,ownedOrder));
            mvc.perform(post("/api/billing/guest-checkout").with(storefront).session(other.session).cookie(other.cookie).with(csrf())).andExpect(status().isOk());
            mvc.perform(get("/api/billing/orders/"+ownedOrder).with(storefront).cookie(other.cookie)).andExpect(status().isNotFound());
        } finally {
            if(previous==null)System.clearProperty(setting);else System.setProperty(setting,previous);
        }
    }
    @Test void emailAccountCanLogoutAndLoginOnAnotherBrowser() throws Exception {
        Guest g=guest();pay(g,order(g,"coins-500"));String email=email();register(g,email);
        mvc.perform(post("/api/logout").session(g.session).with(csrf())).andExpect(status().isNoContent());assertTrue(g.session.isInvalid());
        Guest other=guest();mvc.perform(post("/api/auth/login").session(other.session).with(csrf()).contentType("application/json").content(credentials(email.toUpperCase(Locale.ROOT)))).andExpect(status().isOk());
        mvc.perform(get("/api/billing/account").session(other.session)).andExpect(jsonPath("$.data.coins").value(500));
    }
    @Test void googleIdentityClaimsGuestWalletWithoutCreatingEmailPasswordAccess() throws Exception {
        Guest g=guest();pay(g,order(g,"coins-500"));String subject="google-claim-"+UUID.randomUUID();
        mvc.perform(get("/api/auth/me").session(g.session).cookie(g.cookie).with(oidcLogin().idToken(t->t.subject(subject)))).andExpect(jsonPath("$.data.authenticated").value(true));
        assertEquals(500L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_email_account WHERE subject=?",Integer.class,subject));
        mvc.perform(get("/api/billing/account").cookie(g.cookie)).andExpect(status().isUnauthorized());
    }
}
