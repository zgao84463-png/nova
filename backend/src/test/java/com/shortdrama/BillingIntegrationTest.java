package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.BillingProperties;
import com.shortdrama.entity.DramaEntity;
import com.shortdrama.service.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL 验证支付隔离、金币和时间权益、并发幂等及 HLS 绕过保护，不调用真实支付。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock"})
@AutoConfigureMockMvc
@Transactional
class BillingIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired BillingService billing;
    @Autowired BillingProperties config; @Autowired AdminCatalogService catalog; @Autowired ObjectMapper json;
    private String subject() { return "billing-test-"+UUID.randomUUID(); }
    private String create(String user,String product) { return billing.createOrder(user,product,UUID.randomUUID().toString()).get("id").toString(); }
    @Test void vipLimitExcludesRenewalsAndCountsHistoricalPurchases(){
        String user=subject(), product="pass-week";
        jdbc.update("UPDATE nova_billing_product SET initial_price_minor=490,enabled=1,deleted=0 WHERE id=?",product);
        String renewal=create(user,product);billing.mockPay(user,renewal);
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        for(int k=0;k<3;k++) billing.mockPay(user,create(user,product));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->create(user,product)).getStatus().value());
        assertNotNull(create(subject(),product));
    }
    private void assertOfferState(String user, String product, boolean reached) {
        JsonNode items = json.valueToTree(billing.products(user).get("items"));
        for (JsonNode item : items) {
            if (!product.equals(item.path("id").asText())) continue;
            assertEquals(3, item.path("purchase_limit").asInt());
            assertTrue(item.path("purchase_limit_reached").isBoolean());
            assertEquals(reached, item.path("purchase_limit_reached").asBoolean());
            return;
        }
        fail("The offer must remain visible, including after the third purchase");
    }
    @Test void introductoryOfferAllowsThreePurchasesPerAccount() throws Exception {
        jdbc.update("UPDATE nova_billing_product SET initial_price_minor=490 WHERE id='coins-500'");
        String user=subject(), product="coins-500";
        assertOfferState(user, product, false);
        String first=create(user,product);
        assertEquals(first,create(user,product));
        billing.cancel(user,first);
        assertOfferState(user, product, false);
        String retry=create(user,product);
        assertNotEquals(first,retry);
        billing.mockPay(user,retry);
        billing.mockPay(user,retry);
        assertOfferState(user, product, false);
        String second=create(user,product);
        assertNotEquals(retry,second);
        billing.mockPay(user,second);
        assertOfferState(user, product, false);
        String third=create(user,product);
        assertEquals(third,create(user,product));
        assertOfferState(user, product, false);
        billing.mockPay(user,third);
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND status='PAID'",Integer.class,user));
        assertOfferState(user, product, true);
        assertOfferState(subject(), product, false);
        assertOfferState(null, product, false);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->create(user,product)).getStatus().value());
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,user);
        mvc.perform(get("/api/billing/products").with(oidcLogin().idToken(t->t.subject(user))))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store"))
            .andExpect(jsonPath("$.data.items[?(@.id=='coins-500' && @.purchase_limit_reached==true)]").isNotEmpty());
        mvc.perform(post("/api/billing/orders").with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json")
            .content("{\"productId\":\"coins-500\",\"requestKey\":\""+UUID.randomUUID()+"\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.purchase_limit").value(3));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,user));
        assertNotNull(create(user,"coins-1200"));
    }
    private int drama() {
        DramaEntity value=new DramaEntity();value.setTitle("支付事务测试");
        int id=catalog.create(value,Collections.emptyList()).getId();
        for(int number=1;number<=4;number++) jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,?,?,'https://example.com/video.mp4',0)",id,number,"第"+number+"集");
        billing.savePricing(id,1,30);return id;
    }
    @Test void firstLandingUsesCurrentIdentityAndRespectsPaidEpisodes() throws Exception {
        int id=drama();
        mvc.perform(get("/api/auth/me").param("firstDrama",String.valueOf(id)))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","private, no-store"))
            .andExpect(jsonPath("$.data.firstStream.dramaId").value(id))
            .andExpect(jsonPath("$.data.firstStream.url").value("https://example.com/video.mp4"));
        mvc.perform(get("/api/auth/me")).andExpect(jsonPath("$.data.firstStream").doesNotExist());
        mvc.perform(get("/api/auth/me").param("firstDrama",String.valueOf(id)).with(oidcLogin()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.firstStream").doesNotExist());
        billing.savePricing(id,0,30);
        for(String input:Arrays.asList(String.valueOf(id),"0","-1","2147483648","2147483647","1/stream")){
            mvc.perform(get("/api/auth/me").param("firstDrama",input))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.guest").value(true))
                .andExpect(jsonPath("$.data.firstStream").doesNotExist());
        }
    }
    private MockHttpSession admin() throws Exception {
        MockHttpSession session=new MockHttpSession();session.setAttribute("NOVA_ADMIN_AUTH",Boolean.TRUE);return session;
    }
    @Test void defaultThreeHundredFiftyCoinsChargesOnlyNewPaidEpisodes() {
        int id=drama();jdbc.update("DELETE FROM nova_drama_pricing WHERE drama_id=?",id);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,5,'Episode 5','https://example.com/video.mp4',0)",id);
        assertEquals(350,((Number)billing.pricing(id).get("coinPrice")).intValue());
        assertEquals("350",jdbc.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_drama_pricing' AND column_name='coin_price'",String.class));
        assertEquals(3,((Number)billing.pricing(id).get("freeEpisodes")).intValue());
        String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,1000)",user);
        billing.unlock(user,id,1);assertEquals(1000L,((Number)billing.account(user).get("coins")).longValue());
        billing.unlock(user,id,4);billing.unlock(user,id,4);assertEquals(650L,((Number)billing.account(user).get("coins")).longValue());
        Map<String,Object> quote=billing.batchQuote(user,id,Arrays.asList(1,4,5));
        assertEquals(350L,((Number)quote.get("totalCoins")).longValue());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,id,Arrays.asList(1,4,5),300L,300)).getStatus().value());
        billing.unlockBatch(user,id,Arrays.asList(1,4,5),350L,350);assertEquals(300L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(700,jdbc.queryForObject("SELECT SUM(coins_spent) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        billing.savePricing(id,1,0);assertTrue(billing.canWatch(user,id,5));
    }
    @Test void authenticationCsrfAndAdminIsolation() throws Exception {
        mvc.perform(get("/api/billing/products")).andExpect(status().isOk()).andExpect(jsonPath("$.data.mode").value("mock"));
        mvc.perform(get("/api/billing/account")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/billing/orders").with(oidcLogin()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/billing/products").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/billing/pricing/1").session(admin()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
    }
    @Test void serverPricingSnapshotAndRepeatedPayments() throws Exception {
        String user=subject(),key=UUID.randomUUID().toString();
        String response=mvc.perform(post("/api/billing/orders").with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json")
            .content("{\"productId\":\"coins-500\",\"requestKey\":\""+key+"\",\"priceMinor\":1,\"coins\":999999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.price_minor").value(499)).andExpect(jsonPath("$.data.coins").value(500)).andReturn().getResponse().getContentAsString();
        String id=json.readTree(response).path("data").path("id").asText();
        assertEquals(id,billing.createOrder(user,"coins-500",key).get("id"));
        assertThrows(ResponseStatusException.class,()->billing.createOrder(user,"coins-1200",key));
        jdbc.update("UPDATE nova_billing_product SET coins=999,price_minor=1999 WHERE id='coins-500'");
        billing.mockPay(user,id);billing.mockPay(user,id);
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
        assertEquals(499,((Number)billing.order(user,id).get("price_minor")).intValue());
    }
    /** 实际发布套餐经过服务端下单和重复付款，验证八个充值档位只入账含赠送总量一次。 */
    @Test void referenceCatalogLocksPricesAndCreditsIncludedBonusesOnce() throws Exception {
        com.fasterxml.jackson.databind.JsonNode plans=json.readTree(getClass().getResource("/payment-reference-catalog.json"));
        String user=subject(),prefix="reference-"+UUID.randomUUID().toString().substring(0,8)+"-";
        long expected=0;int index=0;
        for(com.fasterxml.jackson.databind.JsonNode plan:plans) {
            com.fasterxml.jackson.databind.node.ObjectNode fields=((com.fasterxml.jackson.databind.node.ObjectNode)plan).deepCopy();fields.remove("id");
            BillingService.Product product=json.treeToValue(fields,BillingService.Product.class);
            String id=prefix+(index++);billing.saveProduct(id,product);
            Map<String,Object> order=billing.createOrder(user,id,UUID.randomUUID().toString());
            assertEquals(product.priceMinor,((Number)order.get("price_minor")).intValue());
            assertEquals(product.coins,((Number)order.get("coins")).intValue());
            assertEquals(product.bonusCoins,((Number)order.get("bonus_coins")).intValue());
            assertEquals(product.durationHours,((Number)order.get("duration_hours")).intValue());
            product.priceMinor=1;if("COINS".equals(product.kind)){product.coins=1;product.bonusCoins=0;}billing.saveProduct(id,product);
            String orderId=order.get("id").toString();billing.mockPay(user,orderId);billing.mockPay(user,orderId);
            expected+=((Number)order.get("coins")).longValue();
            assertEquals(expected,((Number)billing.account(user).get("coins")).longValue());
            assertEquals(((Number)order.get("price_minor")).intValue(),((Number)billing.order(user,orderId).get("price_minor")).intValue());
        }
        assertEquals(8,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=? AND kind='RECHARGE'",Integer.class,user));
    }
    @Test void novaReusesOnlyMatchingLiveOrders() {
        String user=subject(), product="coins-500";
        jdbc.update("UPDATE nova_billing_product SET initial_price_minor=2990,price_minor=2990 WHERE id=?",product);
        String first=create(user,product);
        assertEquals(first,create(user,product));
        assertNotEquals(first,create(subject(),product));
        assertNotEquals(first,create(user,"coins-1200"));
        jdbc.update("UPDATE nova_billing_product SET price_minor=3490 WHERE id=?",product);
        String repriced=create(user,product);
        assertNotEquals(first,repriced);
        assertEquals(2990,((Number)billing.order(user,first).get("renewal_price_minor")).intValue());
        jdbc.update("UPDATE nova_payment_order SET expires_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND WHERE id=?",repriced);
        String fresh=create(user,product);
        assertNotEquals(repriced,fresh);
        billing.cancel(user,fresh);
        String replacement=create(user,product);
        assertNotEquals(fresh,replacement);
        billing.mockPay(user,replacement);
        assertNotEquals(replacement,create(user,product));
    }
    @Test void ownershipCancellationAndExpiry() {
        String user=subject(),id=create(user,"coins-500"),other=subject();
        assertThrows(ResponseStatusException.class,()->billing.mockPay(other,id));
        assertThrows(ResponseStatusException.class,()->billing.order(other,id));
        billing.cancel(user,id);billing.cancel(user,id);
        assertThrows(ResponseStatusException.class,()->billing.mockPay(user,id));
        String expired=create(user,"coins-500");jdbc.update("UPDATE nova_payment_order SET expires_at=? WHERE id=?",java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(1),java.time.ZoneOffset.UTC),expired);
        assertEquals("EXPIRED",billing.order(user,expired).get("status"));
        assertThrows(ResponseStatusException.class,()->billing.mockPay(user,expired));
        assertEquals(0L,((Number)billing.account(user).get("coins")).longValue());
    }
    /** 赠送数量由服务端保存，订单锁定拆分与总量；重复支付不重复入账，也不再次叠加赠送。 */
    @Test void bonusSnapshotCannotBeInflatedAndCreditsTotalOnlyOnce() throws Exception {
        String user=subject(),product="test-bonus-"+UUID.randomUUID().toString().substring(0,8),key=UUID.randomUUID().toString();
        mvc.perform(put("/api/admin/billing/products/"+product).session(admin()).with(csrf()).contentType("application/json")
            .content("{\"title\":\"Bonus pack\",\"kind\":\"COINS\",\"priceMinor\":999,\"coins\":1200,\"bonusCoins\":200}"))
            .andExpect(status().isOk());
        String response=mvc.perform(post("/api/billing/orders").with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json")
            .content("{\"productId\":\""+product+"\",\"requestKey\":\""+key+"\",\"coins\":999999,\"bonusCoins\":999999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.coins").value(1200)).andExpect(jsonPath("$.data.bonus_coins").value(200))
            .andReturn().getResponse().getContentAsString();
        String id=json.readTree(response).path("data").path("id").asText();
        jdbc.update("UPDATE nova_billing_product SET coins=1500,bonus_coins=500,price_minor=1499 WHERE id=?",product);
        assertEquals(id,billing.createOrder(user,product,key).get("id"));
        billing.mockPay(user,id);billing.mockPay(user,id);
        assertEquals(1200L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(200,((Number)billing.order(user,id).get("bonus_coins")).intValue());
        assertEquals(999,((Number)billing.order(user,id).get("price_minor")).intValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
        assertEquals(1200L,jdbc.queryForObject("SELECT delta FROM nova_coin_ledger WHERE subject=?",Long.class,user));
    }
    /** 不允许负赠送、赠送占满或超过总量，时间订阅不能夹带金币赠送。 */
    @Test void adminRejectsInvalidBonusAndSupportsStandardPacks() throws Exception {
        for(int bonus:new int[]{-1,500,501}) {
            mvc.perform(put("/api/admin/billing/products/test-invalid-bonus").session(admin()).with(csrf()).contentType("application/json")
                .content("{\"title\":\"Bad bonus\",\"kind\":\"COINS\",\"priceMinor\":499,\"coins\":500,\"bonusCoins\":"+bonus+"}"))
                .andExpect(status().isBadRequest());
        }
        mvc.perform(put("/api/admin/billing/products/test-invalid-bonus").session(admin()).with(csrf()).contentType("application/json")
            .content("{\"title\":\"Bad time pass\",\"kind\":\"TIME\",\"priceMinor\":999,\"durationHours\":168,\"bonusCoins\":1}"))
            .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/billing/products/test-no-bonus").session(admin()).with(csrf()).contentType("application/json")
            .content("{\"title\":\"Standard pack\",\"kind\":\"COINS\",\"priceMinor\":499,\"coins\":500,\"bonusCoins\":0}"))
            .andExpect(status().isOk());
        String user=subject(),id=create(user,"test-no-bonus");billing.mockPay(user,id);
        assertEquals(0,((Number)billing.order(user,id).get("bonus_coins")).intValue());
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
    }
    @Test void coinsUnlockOnceAndInsufficientBalanceNeverDebits() throws Exception {
        int id=drama();String user=subject();
        mvc.perform(get("/api/dramas/"+id+"/episodes/1/stream").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/"+id+"/episodes/2/stream").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isPaymentRequired());
        assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,2));
        String order=create(user,"coins-500");billing.mockPay(user,order);
        billing.unlock(user,id,1);billing.unlock(user,id,2);billing.unlock(user,id,2);
        assertEquals(470L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        mvc.perform(get("/api/dramas/"+id+"/episodes/2/stream").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,999));
    }
    @Test void timePassExtendsAndExpiresWithoutSpendingCoins() {
        int id=drama();String user=subject(),first=create(user,"pass-day-offer");billing.mockPay(user,first);
        Instant until=Instant.parse(billing.account(user).get("subscriptionUntil").toString());
        assertTrue(until.isAfter(Instant.now().plusSeconds(86390)));
        billing.mockPay(user,first);assertEquals(until.toString(),billing.account(user).get("subscriptionUntil"));
        String second=create(user,"pass-week");billing.mockPay(user,second);
        assertEquals(until.plusSeconds(168*3600).toString(),billing.account(user).get("subscriptionUntil"));
        billing.unlock(user,id,4);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=?",java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(1),java.time.ZoneOffset.UTC),user);
        assertFalse(billing.canWatch(user,id,4));
        assertEquals(false,billing.account(user).get("subscribed"));
    }
    /** 混合选择免费、已购和重复集数时只收新购买费用，低报金额无效，整批重试不重复扣币。 */
    @Test void batchUnlockQuotesUniqueUnownedEpisodesAndRetriesSafely() throws Exception {
        int drama=drama();String user=subject();billing.mockPay(user,create(user,"coins-500"));billing.unlock(user,drama,2);
        List<Integer> episodes=Arrays.asList(1,2,3,3,4);
        Map<String,Object> quote=billing.batchQuote(user,drama,episodes);
        assertEquals(Arrays.asList(3,4),quote.get("payableEpisodes"));assertEquals(60L,quote.get("totalCoins"));assertEquals(2,quote.get("skippedCount"));
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/batch-unlock").with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json")
            .content("{\"episodes\":[1,2,3,3,4],\"expectedCost\":0,\"expectedCoinPrice\":30}"))
            .andExpect(status().isConflict());
        assertEquals(470L,((Number)billing.account(user).get("coins")).longValue());
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/batch-unlock").with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json")
            .content("{\"episodes\":[1,2,3,3,4],\"expectedCost\":60,\"expectedCoinPrice\":30}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.coins").value(410)).andExpect(jsonPath("$.data.batch.totalCoins").value(60));
        billing.unlockBatch(user,drama,episodes,60L,30);
        assertEquals(410L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
        mvc.perform(get("/api/dramas/"+drama+"/episodes/4/stream").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
    }
    /** 余额不足、非法集数和调价不会产生部分解锁；校验写接口登录身份与 CSRF。 */
    @Test void batchFailuresNeverPartiallyDebitAndPriceChangesRequireConfirmation() throws Exception {
        int drama=drama();String user=subject();billing.account(user);jdbc.update("UPDATE nova_wallet SET coins=45 WHERE subject=?",user);
        List<Integer> episodes=Arrays.asList(2,3);
        assertEquals(false,billing.batchQuote(user,drama,episodes).get("affordable"));
        assertEquals(402,assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,drama,episodes,60L,30)).getStatus().value());
        assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,drama,Arrays.asList(2,999),60L,30));
        assertThrows(ResponseStatusException.class,()->billing.batchQuote(user,drama,Collections.emptyList()));
        assertThrows(ResponseStatusException.class,()->billing.batchQuote(user,drama,Arrays.asList(2,null)));
        assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,drama,episodes,null,30));
        jdbc.update("UPDATE nova_wallet SET coins=500 WHERE subject=?",user);
        billing.savePricing(drama,1,40);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,drama,episodes,60L,30)).getStatus().value());
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/batch-unlock").with(oidcLogin()).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/billing/dramas/"+drama+"/episodes/batch-quote").with(csrf()).contentType("application/json").content("{\"episodes\":[2]}"))
            .andExpect(status().isUnauthorized());
    }
    /** 有效时间通行证覆盖批量选择，不消耗金币、不创建永久解锁；到期后仍需按规则购买。 */
    @Test void batchWithActivePassDoesNotSpendOrCreatePermanentUnlocks() {
        int drama=drama();String user=subject();billing.mockPay(user,create(user,"pass-week"));
        Map<String,Object> result=billing.unlockBatch(user,drama,Arrays.asList(2,3,4),0L,30);
        assertEquals(0L,((Number)result.get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=?",java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(1),java.time.ZoneOffset.UTC),user);
        assertFalse(billing.canWatch(user,drama,4));
    }
    /** 周、月、年按固定天数累加，重复付款不能重复续时，购买时长以订单快照为准。 */
    @Test void weeklyMonthlyAndYearlyPassesUseTheirPurchasedDuration() {
        String user=subject();
        String[] ids={"pass-week","pass-month","pass-year"};
        int[] hours={168,720,8760};
        Instant until=null;
        for(int index=0;index<ids.length;index++) {
            String order=create(user,ids[index]);
            assertEquals(hours[index],((Number)billing.order(user,order).get("duration_hours")).intValue());
            // 管理员调价或修改时长后，已创建的订单仍按原来的周、月、年时长开通。
            jdbc.update("UPDATE nova_billing_product SET duration_hours=24 WHERE id=?",ids[index]);
            Instant before=Instant.now();billing.mockPay(user,order);
            Instant next=Instant.parse(billing.account(user).get("subscriptionUntil").toString());
            if(until==null) {
                assertFalse(next.isBefore(before.plusSeconds(hours[index]*3600L).minusMillis(1)));
                assertFalse(next.isAfter(Instant.now().plusSeconds(hours[index]*3600L)));
            } else assertEquals(until.plusSeconds(hours[index]*3600L),next);
            billing.mockPay(user,order);
            assertEquals(next.toString(),billing.account(user).get("subscriptionUntil"));
            assertEquals(0L,((Number)billing.account(user).get("coins")).longValue());
            until=next;
        }
    }
    @Test void directMediaAndHlsSegmentsCannotBypassPaywall() throws Exception {
        int id=drama();
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,output_path,status,created_by) VALUES (?,4,'付费','4.mp4','r2:nova/a.mp4','r2:nova/hls/test-paid/index.m3u8','COMPLETED','admin')",id);
        long job=jdbc.queryForObject("SELECT id FROM nova_transcode_job WHERE drama_id=?",Long.class,id);
        mvc.perform(get("/api/media/"+job).with(oidcLogin())).andExpect(status().isPaymentRequired());
        mvc.perform(get("/api/media/"+job+"/hls/index.m3u8").with(oidcLogin())).andExpect(status().isPaymentRequired());
        mvc.perform(get("/api/media/"+job+"/hls/index.m3u8").param("key","nova/hls/test-paid/segment-00000.ts").with(oidcLogin())).andExpect(status().isPaymentRequired());
    }
    @Test void disabledModeAndDisabledUserCannotReceiveBenefits() throws Exception {
        String user=subject(),id=create(user,"coins-500");
        try {
            config.setMode("paypal");
            assertThrows(ResponseStatusException.class,()->billing.mockPay(user,id));
            assertThrows(ResponseStatusException.class,()->create(user,"coins-500"));
            assertEquals("unavailable",billing.products().get("mode"));
        } finally { config.setMode("mock"); }
        mvc.perform(get("/api/auth/me").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject=?",user);
        mvc.perform(post("/api/billing/orders/"+id+"/mock-pay").with(oidcLogin().idToken(t->t.subject(user))).with(csrf())).andExpect(status().isForbidden());
        assertEquals(0L,((Number)billing.account(user).get("coins")).longValue());
    }
    @Test void adminProductValidationOffSaleAndFinancialRecordRetention() throws Exception {
        MockHttpSession session=admin();String user=subject(),id=create(user,"coins-500");
        mvc.perform(get("/api/auth/me").with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        mvc.perform(put("/api/admin/billing/products/test-negative").session(session).with(csrf()).contentType("application/json").content("{\"title\":\"bad\",\"kind\":\"COINS\",\"priceMinor\":-1,\"coins\":500}")).andExpect(status().isBadRequest());
        jdbc.update("UPDATE nova_billing_product SET enabled=FALSE WHERE id='coins-500'");
        assertThrows(ResponseStatusException.class,()->create(user,"coins-500"));
        billing.mockPay(user,id);
        mvc.perform(delete("/api/admin/users/"+user).session(session).with(csrf())).andExpect(status().isConflict());
        mvc.perform(get("/api/admin/billing/orders").param("q",user).session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].status").value("PAID"));
    }
    /** 单独提交的测试数据用于真实并发，结束后按唯一 subject 和短剧 ID 精确清理。 */
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentPaymentsAndUnlocksRemainIdempotent() throws Exception {
        String user=subject();int drama=drama();ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Set<String> ids=ConcurrentHashMap.newKeySet();
            parallel(pool,()->ids.add(create(user,"coins-500")));
            assertEquals(1,ids.size());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,user));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='CHECKOUT'",Integer.class,user));
            String order=ids.iterator().next();
            parallel(pool,()->billing.mockPay(user,order));
            parallel(pool,()->billing.unlock(user,drama,2));
            assertEquals(470L,((Number)billing.account(user).get("coins")).longValue());
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
            parallel(pool,()->billing.unlockBatch(user,drama,Arrays.asList(2,3,4),60L,30));
            assertEquals(410L,((Number)billing.account(user).get("coins")).longValue());
            assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
            assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM nova_episode_unlock WHERE subject=?",user);jdbc.update("DELETE FROM nova_coin_ledger WHERE subject=?",user);
            jdbc.update("DELETE FROM nova_payment_order WHERE subject=?",user);jdbc.update("DELETE FROM nova_wallet WHERE subject=?",user);
            jdbc.update("DELETE FROM nova_drama_pricing WHERE drama_id=?",drama);catalog.delete(drama);
        }
    }
    @Test void retentionPlacementPersistsWithoutChangingOrderPricing() throws Exception {
        BillingService.Product pack = new BillingService.Product();
        pack.title="Retention pack"; pack.kind="COINS"; pack.priceMinor=399; pack.coins=439; pack.bonusCoins=40; pack.displayStage="BONUS";
        String id="bonus-"+UUID.randomUUID().toString().substring(0,8);
        billing.saveProduct(id,pack);
        assertEquals("BONUS",jdbc.queryForObject("SELECT display_stage FROM nova_billing_product WHERE id=?",String.class,id));
        mvc.perform(get("/api/billing/products")).andExpect(status().isOk()).andExpect(jsonPath("$.data.items[?(@.id == '"+id+"')].display_stage").value("BONUS"));
        String user=subject(),order=create(user,id);
        pack.priceMinor=599; pack.coins=699; pack.bonusCoins=100; pack.displayStage="GIFT"; billing.saveProduct(id,pack);
        billing.mockPay(user,order); billing.mockPay(user,order);
        assertEquals(439L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(399,((Number)billing.order(user,order).get("price_minor")).intValue());
        assertEquals(40,((Number)billing.order(user,order).get("bonus_coins")).intValue());
        pack.displayStage="INVALID"; assertThrows(ResponseStatusException.class,()->billing.saveProduct(id,pack));
        pack.displayStage=null; assertThrows(ResponseStatusException.class,()->billing.saveProduct(id,pack));
        pack.displayStage="BONUS";pack.kind="TIME";pack.coins=0;pack.bonusCoins=0;pack.durationHours=24;
        billing.saveProduct(id,pack);
        pack.displayStage="GIFT";billing.saveProduct(id,pack);
        mvc.perform(put("/api/admin/billing/products/"+id).with(oidcLogin()).with(csrf()).contentType("application/json").content(json.writeValueAsString(pack))).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/billing/products/"+id).session(admin()).contentType("application/json").content(json.writeValueAsString(pack))).andExpect(status().isForbidden());
    }

    @Test void bothEntitlementTypesCanBeCreatedInEveryPlacement() throws Exception {
        for(String stage:Arrays.asList("PRIMARY","GIFT","BONUS"))for(String kind:Arrays.asList("COINS","TIME")){
            BillingService.Product pack=new BillingService.Product();pack.title="Placement test";pack.kind=kind;pack.priceMinor=999;pack.displayStage=stage;
            pack.coins="COINS".equals(kind)?500:0;pack.durationHours="TIME".equals(kind)?168:0;
            String id="placement-"+UUID.randomUUID().toString().substring(0,8);
            mvc.perform(put("/api/admin/billing/products/"+id).session(admin()).with(csrf()).contentType("application/json").content(json.writeValueAsString(pack))).andExpect(status().isOk());
            assertEquals(stage,jdbc.queryForObject("SELECT display_stage FROM nova_billing_product WHERE id=?",String.class,id));
            mvc.perform(get("/api/billing/products")).andExpect(jsonPath("$.data.items[?(@.id == '"+id+"')].kind").value(kind));
            String user=subject(),order=create(user,id);billing.mockPay(user,order);
            if("COINS".equals(kind))assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
            else assertEquals(Boolean.TRUE,billing.account(user).get("subscribed"));
        }
    }
    @Test void productDeletionPreservesPendingOrdersAndCannotBeUndoneBySaveOrSeed() throws Exception {
        String id="coins-500",user=subject(),order=create(user,id);
        Map<String,Object> snapshot=billing.order(user,order);
        mvc.perform(delete("/api/admin/billing/products/"+id)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/billing/products/"+id).session(admin())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/billing/products/"+id).session(admin()).with(csrf())).andExpect(status().isOk());
        assertTrue(billing.adminProducts().stream().noneMatch(p->id.equals(p.get("id"))));
        mvc.perform(get("/api/billing/products")).andExpect(jsonPath("$.data.items[?(@.id == '"+id+"')]").isEmpty());
        assertThrows(ResponseStatusException.class,()->create(user,id));
        billing.mockPay(user,order);
        assertEquals(snapshot.get("price_minor"),billing.order(user,order).get("price_minor"));
        assertEquals(((Number)snapshot.get("coins")).longValue(),((Number)billing.account(user).get("coins")).longValue());
        BillingService.Product pack=new BillingService.Product();pack.title="Cannot restore";pack.kind="COINS";pack.priceMinor=499;pack.coins=500;
        assertEquals(409,assertThrows(ResponseStatusException.class,()->billing.saveProduct(id,pack)).getStatus().value());
        new com.shortdrama.config.BillingSchemaInitializer(jdbc).init();
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT deleted FROM nova_billing_product WHERE id=?",Boolean.class,id));
        assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT enabled FROM nova_billing_product WHERE id=?",Boolean.class,id));
        mvc.perform(delete("/api/admin/billing/products/"+id).session(admin()).with(csrf())).andExpect(status().isOk());
        mvc.perform(delete("/api/admin/billing/products/not-found-"+UUID.randomUUID().toString().substring(0,8)).session(admin()).with(csrf())).andExpect(status().isNotFound());
    }

    @Test void singlePaidEpisodesCannotSkipEarlierUnownedEpisodes() {
        int id=drama();String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,500)",user);
        ResponseStatusException error=assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,4));
        assertEquals(409,error.getStatus().value());assertTrue(error.getReason().contains("episode 2 first"));
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        billing.unlock(user,id,2);billing.unlock(user,id,2);
        assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,4));
        billing.unlock(user,id,3);billing.unlock(user,id,4);
        assertEquals(410L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=? AND kind='UNLOCK'",Integer.class,user));
    }
    @Test void noncontiguousBatchQuoteAndPurchaseRejectWithoutPartialSpending() {
        int id=drama();String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,500)",user);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->billing.batchQuote(user,id,Arrays.asList(2,4))).getStatus().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->billing.unlockBatch(user,id,Arrays.asList(2,4),60L,30)).getStatus().value());
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
        billing.unlockBatch(user,id,Arrays.asList(4,2,3,2),90L,30);
        assertEquals(410L,((Number)billing.account(user).get("coins")).longValue());assertTrue(billing.canWatch(user,id,4));
    }
    @Test void historicalLaterPurchasesRemainPlayableButCannotBridgeEarlierGaps() {
        int id=drama();String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,500)",user);
        jdbc.update("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) VALUES (?,?,4,30,UTC_TIMESTAMP(3))",user,id);
        assertTrue(billing.canWatch(user,id,4));billing.unlock(user,id,4);
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,3));
        billing.unlock(user,id,2);billing.unlock(user,id,3);assertEquals(440L,((Number)billing.account(user).get("coins")).longValue());
    }
    @Test void unavailableEpisodeNumbersDoNotCreateAnImpossiblePurchaseRequirement() {
        int id=drama();String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,500)",user);
        jdbc.update("DELETE FROM nova_episode WHERE drama_id=? AND number=2",id);
        billing.unlock(user,id,3);billing.unlock(user,id,4);assertEquals(440L,((Number)billing.account(user).get("coins")).longValue());
    }
    @Test void noFreeEpisodesStillRequiresTheFirstEpisode() {
        int id=drama();billing.savePricing(id,0,30);String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins) VALUES (?,500)",user);
        assertThrows(ResponseStatusException.class,()->billing.unlock(user,id,2));
        billing.unlock(user,id,1);billing.unlock(user,id,2);assertEquals(440L,((Number)billing.account(user).get("coins")).longValue());
    }
    @Test void activeVipAndZeroPricedEpisodesNeverRequireSequentialCoinPurchases() {
        int id=drama();String user=subject();jdbc.update("INSERT INTO nova_wallet(subject,coins,subscription_until) VALUES (?,500,?)",user,java.time.LocalDateTime.ofInstant(Instant.now().plusSeconds(3600),java.time.ZoneOffset.UTC));
        billing.unlock(user,id,4);assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        jdbc.update("UPDATE nova_wallet SET subscription_until=NULL WHERE subject=?",user);billing.savePricing(id,1,0);
        billing.unlock(user,id,4);assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=?",Integer.class,user));
    }
    @Test void priceDisplayModesPersistWithoutChangingAmountsCyclesOrExistingOrders() throws Exception {
        BillingService.Product p=new BillingService.Product();p.title="Quarterly display test";p.kind="TIME";p.priceMinor=4999;p.initialPriceMinor=4999;p.durationHours=2160;
        p.checkoutType="SUBSCRIPTION";p.billingInterval="month";p.intervalCount=3;p.displayStage="PRIMARY";
        String id="display-mode-"+UUID.randomUUID().toString().substring(0,8);billing.saveProduct(id,p);
        assertEquals("AUTO",jdbc.queryForObject("SELECT price_display_mode FROM nova_billing_product WHERE id=?",String.class,id));
        assertEquals("STANDARD",jdbc.queryForObject("SELECT price_display_style FROM nova_billing_product WHERE id=?",String.class,id));
        String user=subject(),order=create(user,id);Map<String,Object> snapshot=billing.order(user,order);
        for(String mode:Arrays.asList("DAILY","FULL","AUTO")){
            p.priceDisplayMode=mode;p.priceDisplayStyle="FULL".equals(mode)?"STANDARD":"COIN";
            mvc.perform(put("/api/admin/billing/products/"+id).param("edit","true").session(admin()).with(csrf()).contentType("application/json").content(json.writeValueAsString(p))).andExpect(status().isOk());
            Map<String,Object> product=jdbc.queryForMap("SELECT * FROM nova_billing_product WHERE id=?",id);
            assertEquals(p.priceDisplayStyle,product.get("price_display_style"));assertEquals(mode,product.get("price_display_mode"));assertEquals(4999,product.get("price_minor"));assertEquals(4999,product.get("initial_price_minor"));
            assertEquals("month",product.get("billing_interval"));assertEquals(3,product.get("interval_count"));assertEquals(2160,product.get("duration_hours"));
            assertEquals(snapshot,billing.order(user,order));
            mvc.perform(get("/api/billing/products")).andExpect(jsonPath("$.data.items[?(@.id == '"+id+"')].price_display_mode").value(mode));
        }
        p.priceDisplayMode="DAILY";p.priceDisplayStyle="COIN";billing.saveProduct(id,p);p.priceDisplayMode=null;p.priceDisplayStyle=null;billing.saveProduct(id,p);
        assertEquals("COIN",jdbc.queryForObject("SELECT price_display_style FROM nova_billing_product WHERE id=?",String.class,id));
        assertEquals("DAILY",jdbc.queryForObject("SELECT price_display_mode FROM nova_billing_product WHERE id=?",String.class,id));
        billing.mockPay(user,order);assertEquals(4999,billing.order(user,order).get("price_minor"));
    }
    @Test void invalidPriceDisplayModesCannotMutateProducts() {
        BillingService.Product p=new BillingService.Product();p.title="Display validation";p.kind="COINS";p.priceMinor=999;p.coins=500;
        p.priceDisplayMode="DAILY";assertEquals(400,assertThrows(ResponseStatusException.class,()->billing.saveProduct("invalid-display",p)).getStatus().value());
        p.kind="TIME";p.coins=0;p.durationHours=168;p.priceDisplayMode="hour";
        assertEquals(400,assertThrows(ResponseStatusException.class,()->billing.saveProduct("invalid-display",p)).getStatus().value());
        p.priceDisplayMode="FULL";p.priceDisplayStyle="invalid";
        assertEquals(400,assertThrows(ResponseStatusException.class,()->billing.saveProduct("invalid-display",p)).getStatus().value());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_billing_product WHERE id='invalid-display'",Integer.class));
    }
    private void parallel(ExecutorService pool,Callable<?> task) throws Exception {
        CountDownLatch start=new CountDownLatch(1);
        Future<?> one=pool.submit(()->{start.await();return task.call();}),two=pool.submit(()->{start.await();return task.call();});
        start.countDown();one.get(20,TimeUnit.SECONDS);two.get(20,TimeUnit.SECONDS);
    }
}
