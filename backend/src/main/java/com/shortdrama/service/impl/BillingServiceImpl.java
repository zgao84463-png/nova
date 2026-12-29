package com.shortdrama.service.impl;

import com.shortdrama.service.*;

import com.shortdrama.config.BillingProperties;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.utils.PaymentDeadlockRetry;
import org.springframework.transaction.annotation.Isolation;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 支付与权益服务：服务端定价、订单快照、模拟结算、金币扣减及时间通行证。 */
@Service("billingService")
public class BillingServiceImpl implements BillingService {
    private final JdbcTemplate jdbc;
    private final BillingProperties config;
    private final CatalogService catalog;
    private final TrafficService traffic;
    private final PaymentGateway gateway;
    private final StripeBillingService stripe;
    public BillingServiceImpl(JdbcTemplate jdbc, BillingProperties config, CatalogService catalog,TrafficService traffic,PaymentGateway gateway,StripeBillingService stripe) { this.jdbc=jdbc; this.config=config; this.catalog=catalog; this.traffic=traffic;this.gateway=gateway;this.stripe=stripe; }

    private static final int OFFER_LIMIT=3;
    private boolean purchased(Map<String,Object> row) {
        return row.get("paid_at")!=null || "PAID".equals(row.get("status"));
    }
    private boolean limitedOffer(Map<String,Object> p) {
        return "USD".equalsIgnoreCase(String.valueOf(p.get("currency")))
            && number(p,p.get("initial_price_minor")==null?"price_minor":"initial_price_minor")==490;
    }
    // Use the original charge snapshot even when the plan is repriced or retired.
    private List<Map<String,Object>> offerOrders(String subject,boolean lock) {
        String sql="SELECT "+(lock?"o.*":"o.id")+" FROM nova_payment_order o JOIN nova_billing_product p ON p.id=o.product_id "
            +"WHERE o.subject=? AND p.site_key=? AND o.price_minor=490 AND o.currency='USD' AND o.charge_type='INITIAL' "
            +"AND (o.paid_at IS NOT NULL OR o.status='PAID'"+(lock?" OR o.status='PENDING'":"")+")";
        return jdbc.queryForList(sql+(lock?" ORDER BY o.created_at DESC FOR UPDATE":" LIMIT "+OFFER_LIMIT),subject,BillingSites.current());
    }
    private void checkOffer(Map<String,Object> order) {
        if(order.get("price_minor")!=null && number(order,"price_minor")==490 && "USD".equalsIgnoreCase(String.valueOf(order.get("currency")))
                && offerOrders(order.get("subject").toString(),false).size()>=OFFER_LIMIT) throw offerUsed();
    }
    private ResponseStatusException offerUsed() {
        return new OfferLimitException(OFFER_LIMIT);
    }

    /** 游客可查看套餐，Stripe 模式返回供浏览器初始化的公开密钥。 */
    @Override
    public Map<String,Object> products(String subject) {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("mode", gateway.available() ? config.getMode() : "unavailable");
        result.put("provider", config.getMode().startsWith("stripe")?"Stripe":"Demo");
        if (result.get("mode").toString().startsWith("stripe")) {
            result.put("publishableKey", stripe.publishableKey());
        }
        List<Map<String,Object>> items=jdbc.queryForList("SELECT * FROM nova_billing_product WHERE site_key=? AND enabled=TRUE AND deleted=FALSE ORDER BY sort_order,id",BillingSites.current());
        for(Map<String,Object> p:items){p.put("checkout_type",config.getMode().startsWith("stripe")?stripe.checkoutType(p):"ONE_TIME");p.put("cycle_configured",!"SUBSCRIPTION".equals(p.get("checkout_type"))||number(p,"interval_count")>0);if("TIME".equals(p.get("kind")))p.put("vip_entitlement_mode","FIXED_DURATION");}
        if(items.stream().anyMatch(this::limitedOffer)) {
            boolean used=subject!=null && offerOrders(subject,false).size()>=OFFER_LIMIT;
            // Keep the offer visible so the account can see the explanation on selection.
            // The transactional order and checkout checks remain authoritative.
            for(Map<String,Object> p:items) if(limitedOffer(p)) {
                p.put("purchase_limit",OFFER_LIMIT);
                p.put("purchase_limit_reached",used);
            }
        }
        result.put("items",items);
        return result;
    }
    /** 创建空钱包。持久化余额和截止时间，刷新或重新登录不会丢失权益。 */
    private void ensureWallet(String subject) {
        jdbc.update("INSERT INTO nova_wallet(subject) VALUES (?) ON DUPLICATE KEY UPDATE subject=subject", subject);
    }
    /** 查询当前账户，日期使用 UTC ISO 格式，避免浏览器错误解释 MySQL 本地时区。 */
    @Override
    @Transactional
    public Map<String,Object> account(String subject) {
        ensureWallet(subject);
        Map<String,Object> row = jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE", subject);
        Instant until = entitlementUntil(subject,instant(row.get("subscription_until")));
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("coins", row.get("coins")); result.put("subscriptionUntil", until == null ? null : until.toString());
        result.put("subscribed", until != null && until.isAfter(Instant.now()));
        result.put("unlocks", jdbc.queryForList("SELECT drama_id AS dramaId, episode_number AS episode FROM nova_episode_unlock WHERE subject=? ORDER BY created_at DESC FOR UPDATE", subject));
        return result;
    }
    /** 读取短剧免费集数和单集金币价格，未配置短剧默认前三集免费、后续每集 350 金币。 */
    @Override
    public Map<String,Object> pricing(int dramaId) {
        catalog.requireDrama(dramaId);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT free_episodes AS freeEpisodes,coin_price AS coinPrice FROM nova_drama_pricing WHERE drama_id=?", dramaId);
        Map<String,Object> result=rows.isEmpty()?new LinkedHashMap<>():rows.get(0);
        if(rows.isEmpty()) { result.put("freeEpisodes",3);result.put("coinPrice",350); }
        return result;
    }
    /** 已购单集永久解锁；时间通行证仅在有效期内免金币，游客与登录用户均可观看免费集。 */
    @Override
    public boolean canWatch(String subject,int dramaId,int episode) {
        return canWatch(subject,dramaId,episode,pricing(dramaId));
    }
    private boolean canWatch(String subject,int dramaId,int episode,Map<String,Object> policy) {
        if(episode<=number(policy,"freeEpisodes") || number(policy,"coinPrice")==0) return true;
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject=? AND drama_id=? AND episode_number=?",Integer.class,subject,dramaId,episode)>0) return true;
        List<Map<String,Object>> wallets=jdbc.queryForList("SELECT subscription_until FROM nova_wallet WHERE subject=?",subject);
        Instant until=wallets.isEmpty()?null:instant(wallets.get(0).get("subscription_until"));
        until=entitlementUntil(subject,until);
        return until!=null && until.isAfter(Instant.now());
    }
    /** 片源和媒体分片均调用此检查，防止绕过前端付费弹窗直接访问 HLS。 */
    @Override
    public void requireWatch(String subject,int dramaId,int episode) {
        catalog.validateEpisode(dramaId,episode);
        Map<String,Object> policy=pricing(dramaId);
        // 邮箱注册会沿用旧 subject，因此按账户类型识别匿名身份，不能按 guest: 前缀判断。
        if (episode>number(policy,"freeEpisodes") && number(policy,"coinPrice")>0
                && jdbc.queryForObject("SELECT COUNT(*) FROM nova_user WHERE subject=? AND account_kind='GUEST'",Integer.class,subject)>0
                && !(BillingSites.guestEntitlementsEnabled() && jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM nova_account_activity WHERE subject=? AND event_name='REGISTER' AND content_id=?)",
                    Integer.class,subject,AccountIdentityService.GUEST_CHECKOUT_REGISTRATION)==1))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in to watch paid episodes.");
        if(!canWatch(subject,dramaId,episode,policy)) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,"该集需要金币解锁或开通时间订阅");
    }
    /** 钱包行锁串行化同账户扣款；重复点击同一集不会重复扣费，余额不足返回 402。 */
    @Override
    @Transactional
    public Map<String,Object> unlock(String subject,int dramaId,int episode) {
        catalog.validateEpisode(dramaId,episode); ensureWallet(subject);
        Map<String,Object> wallet=jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        Map<String,Object> policy=pricing(dramaId);
        Instant until=entitlementUntil(subject,instant(wallet.get("subscription_until")));
        // 使用当前读而非事务快照，等待钱包锁的重复请求能看到前一请求刚提交的解锁记录。
        Set<Integer> owned=new HashSet<>();
        for(Map<String,Object> item:jdbc.queryForList("SELECT episode_number FROM nova_episode_unlock WHERE subject=? AND drama_id=? FOR UPDATE",subject,dramaId))owned.add(number(item,"episode_number"));
        if(episode<=number(policy,"freeEpisodes") || number(policy,"coinPrice")==0 || owned.contains(episode) || until!=null&&until.isAfter(Instant.now())) return account(subject);
        SortedSet<Integer> available=new TreeSet<>();
        for(Map<String,Object> item:catalog.episodes(dramaId))available.add(number(item,"number"));
        requireSequentialPurchase(number(policy,"freeEpisodes"),available,owned,Collections.singletonList(episode));
        int price=number(policy,"coinPrice");
        long balance=((Number)wallet.get("coins")).longValue();
        if(balance<price) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,"金币不足，请充值或选择时间订阅");
        jdbc.update("UPDATE nova_wallet SET coins=coins-? WHERE subject=?",price,subject);
        jdbc.update("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) VALUES (?,?,?,?,?)",subject,dramaId,episode,price,utc(Instant.now()));
        ledger(subject,-price,balance-price,"UNLOCK",dramaId+":"+episode,"解锁第 "+episode+" 集");
        activity(subject,"UNLOCK",dramaId+":"+episode);
        return account(subject);
    }
    /** 批量购买报价由服务器计算，排除免费集、已购集和有效通行证覆盖的集数。 */
    @Override
    @Transactional
    public Map<String,Object> batchQuote(String subject,int dramaId,List<Integer> episodes) {
        ensureWallet(subject);
        Map<String,Object> wallet=jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        return calculateBatch(subject,dramaId,episodes,wallet);
    }
    /** 全批次在同一事务中解锁；余额不足或报价改变时一集也不扣，重复请求不重复购买。 */
    @Override
    @Transactional
    public Map<String,Object> unlockBatch(String subject,int dramaId,List<Integer> episodes,Long expectedCost,Integer expectedCoinPrice) {
        ensureWallet(subject);
        Map<String,Object> wallet=jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        Map<String,Object> quote=calculateBatch(subject,dramaId,episodes,wallet);
        @SuppressWarnings("unchecked") List<Integer> payable=(List<Integer>)quote.get("payableEpisodes");
        long cost=((Number)quote.get("totalCoins")).longValue();
        int price=number(quote,"coinPrice");
        if(expectedCost==null || expectedCost<0 || expectedCoinPrice==null || expectedCoinPrice<0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请先确认批量购买报价");
        // 全部已获得权限的重复提交直接返回，不受旧报价影响；其余情况要求用户重新确认变化。
        if(!payable.isEmpty() && (expectedCost!=cost || expectedCoinPrice!=price))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"批量购买报价已变化，请重新确认");
        long balance=((Number)wallet.get("coins")).longValue();
        if(balance<cost) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,"金币不足，请充值或选择时间订阅");
        if(!payable.isEmpty()) {
            jdbc.update("UPDATE nova_wallet SET coins=coins-? WHERE subject=?",cost,subject);
            List<Object[]> unlocks=new ArrayList<>(), entries=new ArrayList<>();
            java.time.LocalDateTime now=utc(Instant.now());
            for(int episode:payable) {
                balance-=price;
                unlocks.add(new Object[]{subject,dramaId,episode,price,now});
                entries.add(new Object[]{subject,-price,balance,"UNLOCK",dramaId+":"+episode,"批量解锁第 "+episode+" 集",now});
            }
            jdbc.batchUpdate("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) VALUES (?,?,?,?,?)",unlocks);
            jdbc.batchUpdate("INSERT INTO nova_coin_ledger(subject,delta,balance_after,kind,reference_id,description,created_at) VALUES (?,?,?,?,?,?,?)",entries);
        }
        if(!payable.isEmpty())activity(subject,"BATCH_UNLOCK",dramaId+":"+payable.size());
        Map<String,Object> result=account(subject);result.put("batch",quote);return result;
    }
    /** 按当前钱包锁与权益计算唯一集数，校验整部短剧归属，避免逐集查询和跨剧购买。 */
    private Map<String,Object> calculateBatch(String subject,int dramaId,List<Integer> episodes,Map<String,Object> wallet) {
        if(episodes==null || episodes.isEmpty() || episodes.size()>10000 || episodes.stream().anyMatch(n->n==null || n<1))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"批量购买集数无效");
        SortedSet<Integer> requested=new TreeSet<>(episodes), valid=new TreeSet<>();
        for(Map<String,Object> item:catalog.episodes(dramaId)) valid.add(number(item,"number"));
        if(!valid.containsAll(requested)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"批量购买包含不存在的剧集");
        Map<String,Object> policy=pricing(dramaId);int price=number(policy,"coinPrice");
        Set<Integer> owned=new HashSet<>();
        for(Map<String,Object> item:jdbc.queryForList("SELECT episode_number FROM nova_episode_unlock WHERE subject=? AND drama_id=? FOR UPDATE",subject,dramaId)) owned.add(number(item,"episode_number"));
        Instant until=entitlementUntil(subject,instant(wallet.get("subscription_until")));
        boolean subscribed=until!=null && until.isAfter(Instant.now());
        List<Integer> payable=new ArrayList<>();
        if(!subscribed && price>0) for(int episode:requested) if(episode>number(policy,"freeEpisodes") && !owned.contains(episode)) payable.add(episode);
        requireSequentialPurchase(number(policy,"freeEpisodes"),valid,owned,payable);
        long cost=payable.size()*(long)price, balance=((Number)wallet.get("coins")).longValue();
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("episodes",requested);result.put("payableEpisodes",payable);result.put("skippedCount",requested.size()-payable.size());
        result.put("coinPrice",price);result.put("totalCoins",cost);result.put("balance",balance);result.put("affordable",balance>=cost);return result;
    }
    /** Wallet locking makes the ownership check authoritative for single and atomic batch purchases. */
    private void requireSequentialPurchase(int freeEpisodes,SortedSet<Integer> available,Set<Integer> owned,List<Integer> payable) {
        if(payable.isEmpty())return;
        int last=Collections.max(payable);Set<Integer> selected=new HashSet<>(payable);
        for(int episode:available) {
            if(episode>=last)break;
            if(episode>freeEpisodes&&!owned.contains(episode)&&!selected.contains(episode))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Unlock episode "+episode+" first. Paid episodes must be purchased in order.");
        }
    }
    /** 订单只接受套餐编号和幂等键，忽略客户端金额，快照保证调价不影响待支付订单。 */
    @Override
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> createOrder(String subject,String productId,String requestKey) {
        String site=BillingSites.current();
        if(jdbc.queryForList("SELECT id FROM nova_billing_product WHERE id=? AND site_key=?",productId,site).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐不属于当前网站");
        PaymentProvider provider=gateway.current();
        if(requestKey==null || !requestKey.matches("[a-zA-Z0-9-]{16,64}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"订单请求标识无效");
        ensureWallet(subject);
        jdbc.queryForMap("SELECT subject FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        List<Map<String,Object>> existing=jdbc.queryForList("SELECT id,product_id FROM nova_payment_order WHERE subject=? AND request_key=?",subject,requestKey);
        if(!existing.isEmpty()) {
            if(!Objects.equals(existing.get(0).get("product_id"),productId)) throw new ResponseStatusException(HttpStatus.CONFLICT,"该请求标识已用于其他套餐");
            return order(subject,existing.get(0).get("id").toString());
        }
        List<Map<String,Object>> products=jdbc.queryForList("SELECT * FROM nova_billing_product WHERE id=? AND site_key=? AND enabled=TRUE AND deleted=FALSE",productId,site);
        if(products.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐不存在或已下架");
        Map<String,Object> product=products.get(0);
        int first=product.get("initial_price_minor")==null?number(product,"price_minor"):number(product,"initial_price_minor");
        if(limitedOffer(product)) {
            List<Map<String,Object>> prior=offerOrders(subject,true);
            if(prior.stream().filter(this::purchased).count()>=OFFER_LIMIT) throw offerUsed();
            for(Map<String,Object> row:prior) {
                if(purchased(row) || !"PENDING".equals(row.get("status"))) continue;
                String pending=row.get("id").toString();
                if(instant(row.get("expires_at")).isAfter(Instant.now())) {
                    if(productId.equals(row.get("product_id")) && provider.mode().equals(row.get("mode"))) return orderView(row);
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"Another $4.90 checkout is pending.");
                }
                // A Stripe session can outlive the local order. Close it before allowing a retry.
                cancel(subject,pending);
            }
        }
        if(provider.mode().startsWith("stripe")&&(first<50||number(product,"price_minor")<50))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Stripe USD payments must be at least US$0.50.");
        String checkoutType=provider.mode().startsWith("stripe")?stripe.checkoutType(product):"ONE_TIME";
        if("SUBSCRIPTION".equals(checkoutType)&&number(product,"interval_count")<1)throw new ResponseStatusException(HttpStatus.CONFLICT,"This plan's renewal interval has not been configured yet.");
        // 同一钱包已加锁。不同页面可能生成不同请求键，仍应复用相同条款的有效首单。
        // 限购套餐由上方专用逻辑处理；不合并续订、其他通道或已变价的订单。
        if (BillingSites.PRIMARY.equals(site) && !limitedOffer(product)) {
            List<Map<String,Object>> pending=jdbc.queryForList(
                "SELECT * FROM nova_payment_order WHERE subject=? AND product_id=? AND mode=? "+
                "AND charge_type='INITIAL' AND status='PENDING' AND paid_at IS NULL AND expires_at>? "+
                "AND price_minor=? AND renewal_price_minor=? AND currency=? AND checkout_type=? "+
                "AND kind=? AND coins=? AND bonus_coins=? AND duration_hours=? "+
                "AND (kind<>'TIME' OR vip_entitlement_mode='FIXED_DURATION') "+
                "AND billing_interval <=> ? AND interval_count <=> ? AND first_renewal_days <=> ? AND second_renewal_days <=> ? "+
                "ORDER BY created_at DESC,id DESC LIMIT 1 FOR UPDATE",
                subject,productId,provider.mode(),utc(Instant.now()),first,product.get("price_minor"),product.get("currency"),checkoutType,
                product.get("kind"),product.get("coins"),product.get("bonus_coins"),product.get("duration_hours"),
                product.get("billing_interval"),product.get("interval_count"),product.get("first_renewal_days"),product.get("second_renewal_days"));
            if (!pending.isEmpty()) return orderView(pending.get(0));
        }
        String id=UUID.randomUUID().toString().replace("-",""); Instant now=Instant.now();
        // 总金币与其中赠送部分一起保存快照，后台修改赠送方案不会影响待付款订单。
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,bonus_coins,duration_hours,mode,created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",id,subject,requestKey,productId,product.get("title"),product.get("kind"),first,product.get("currency"),product.get("coins"),product.get("bonus_coins"),product.get("duration_hours"),provider.mode(),utc(now),utc(now.plusSeconds(1800)));
        jdbc.update("UPDATE nova_payment_order SET checkout_type=?,billing_interval=?,interval_count=? WHERE id=?",checkoutType,product.get("billing_interval"),product.get("interval_count"),id);
        jdbc.update("UPDATE nova_payment_order SET renewal_price_minor=? WHERE id=?",product.get("price_minor"),id);
        jdbc.update("UPDATE nova_payment_order SET first_renewal_days=?,second_renewal_days=? WHERE id=?",product.get("first_renewal_days"),product.get("second_renewal_days"),id);
        if("TIME".equals(product.get("kind")))jdbc.update("UPDATE nova_payment_order SET vip_entitlement_mode='FIXED_DURATION' WHERE id=?",id);
        activity(subject,"CHECKOUT",id);
        traffic.orderCreated(subject,id);
        return order(subject,id);
    }
    /** 订单仅限所属账户查询；过期状态在响应中计算，不能再结算过期或取消订单。 */
    @Override
    public Map<String,Object> order(String subject,String id) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND subject=?",id,subject);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");
        return orderView(rows.get(0));
    }
    /** 旧模拟入口兼容现有调用，实际走统一通道捕获与结算流程。 */
    @Override
    @Transactional
    public Map<String,Object> mockPay(String subject,String id) {
        if(!config.isMock()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"模拟支付已关闭");
        return pay(subject,id);
    }
    /** 统一付款入口：通道验证成功后才发放权益；前端不能指定收款结果或金额。 */
    @Override
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> pay(String subject,String id) {
        // createOrder already created this wallet. Lock the existing row exactly as Stripe does.
        // Never acquire an insert/duplicate-key lock while a webhook is settling this account.
        List<Map<String,Object>> wallets=jdbc.queryForList("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        if(wallets.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");
        Map<String,Object> wallet=wallets.get(0);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND subject=? FOR UPDATE",id,subject);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");
        Map<String,Object> order=rows.get(0);
        PaymentProvider provider=gateway.forOrder(order);
        if("PAID".equals(order.get("status"))) return orderView(order);
        if(provider.mode().startsWith("stripe")) {
            stripe.reconcile(order);
            return order(subject,id);
        }
        if(!"PENDING".equals(order.get("status")) || !instant(order.get("expires_at")).isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"订单已取消或过期，请重新购买");
        checkOffer(order);
        PaymentProvider.Receipt receipt=provider.capture(Collections.unmodifiableMap(order));
        if(receipt==null||!id.equals(receipt.orderId)||!order.get("mode").equals(receipt.mode)||!order.get("currency").equals(receipt.currency)||number(order,"price_minor")!=receipt.amountMinor||receipt.reference==null||receipt.reference.trim().isEmpty()||receipt.reference.length()>100)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"支付结果与订单不一致");
        Instant now=Instant.now();
        if("COINS".equals(order.get("kind"))) {
            // coins 已经包含 bonus_coins，只按总量入账一次，不能再额外相加。
            int coins=number(order,"coins"); long balance=((Number)wallet.get("coins")).longValue();
            jdbc.update("UPDATE nova_wallet SET coins=coins+? WHERE subject=?",coins,subject);
            ledger(subject,coins,balance+coins,"RECHARGE",id,("mock".equals(order.get("mode"))?"模拟充值：":"充值：")+order.get("title"));
        } else {
            Instant until=instant(wallet.get("subscription_until"));
            Instant start=until!=null && until.isAfter(now)?until:now;
            jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=?",utc(start.plusSeconds(number(order,"duration_hours")*3600L)),subject);
        }
        jdbc.update("UPDATE nova_payment_order SET status='PAID',provider_ref=?,paid_at=? WHERE id=?",receipt.reference,utc(now),id);
        activity(subject,"COINS".equals(order.get("kind"))?"RECHARGE":"SUBSCRIBE",id);
        traffic.orderPaid(id);
        return order(subject,id);
    }
    /** 统一获取结账入口，未来 PayPal 适配器返回跳转链接，当前模拟通道直接捕获。 */
    @Override
    public Map<String,Object> checkout(String subject,String id) {
        return PaymentDeadlockRetry.run(()->{
            Map<String,Object> order=order(subject,id);
            if(!"PENDING".equals(order.get("status")))throw new ResponseStatusException(HttpStatus.CONFLICT,"订单已支付、取消或过期");
            checkOffer(order);
            return gateway.forOrder(order).checkout(Collections.unmodifiableMap(order));
        });
    }
    /** 只取消本人未付款订单；重复取消幂等，已付款不能从客户端撤销权益。 */
    @Override
    @Transactional
    public void cancel(String subject,String id) {
        Map<String,Object> order=order(subject,id);
        if("PAID".equals(order.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"已支付订单不能取消");
        if(order.get("mode").toString().startsWith("stripe"))stripe.expire(order);
        int changed=jdbc.update("UPDATE nova_payment_order SET status='CANCELLED' WHERE id=? AND subject=? AND status='PENDING'",id,subject);
        if(changed==0 && "PAID".equals(order(subject,id).get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"订单已支付");
    }
    /** 最近 100 笔个人订单与金币流水，包含真实保存的余额变动。 */
    @Override
    public Map<String,Object> history(String subject) {
        Map<String,Object> result=new LinkedHashMap<>();
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE subject=? ORDER BY created_at DESC,id DESC LIMIT 100",subject);
        orders.forEach(this::orderView); result.put("orders",orders);
        List<Map<String,Object>> ledger=jdbc.queryForList("SELECT delta,balance_after AS balanceAfter,kind,description,created_at AS createdAt FROM nova_coin_ledger WHERE subject=? ORDER BY id DESC LIMIT 100",subject);
        ledger.forEach(row->row.put("createdAt",instant(row.get("createdAt")).toString()));result.put("ledger",ledger);
        return result;
    }
    /** 后台查询订单，模拟数据单独标识，不能作为真实收款业绩。 */
    @Override
    public Map<String,Object> adminOrders(int page,String query,int size) {
        Pagination.validate(page,size);
        if(page<1||page>100000 || query.length()>255) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"查询条件无效");
        String pattern="%"+query.trim()+"%";
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("total",jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE id LIKE ? OR subject LIKE ?",Long.class,pattern,pattern));
        page=Pagination.current(page,size,((Number)result.get("total")).longValue());result.put("size",size);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id LIKE ? OR subject LIKE ? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",pattern,pattern,size,(page-1)*size);
        rows.forEach(this::orderView);result.put("items",rows);result.put("page",page);return result;
    }
    /** Validate independent first/renewal amounts and optional introductory renewal phases. */
    @Override
    @Transactional
    public void saveProduct(String id,Product value) { writeProduct(id,value,false); }
    @Override
    @Transactional
    public void createProduct(String id,Product value) { writeProduct(id,value,true); }

    private void writeProduct(String id,Product value,boolean createOnly) {
        if(value!=null && value.priceDisplayStyle!=null && !Arrays.asList("STANDARD","COIN").contains(value.priceDisplayStyle))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"价格展示样式无效");
        if(value!=null && value.priceDisplayMode!=null && (!Arrays.asList("AUTO","FULL","DAILY").contains(value.priceDisplayMode)
            || "DAILY".equals(value.priceDisplayMode) && !"TIME".equals(value.kind)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"价格展示方式无效；按天折算仅适用于时间订阅");
        if(value!=null&&(value.firstRenewalDays!=null||value.secondRenewalDays!=null)&&
            (value.firstRenewalDays==null||value.secondRenewalDays==null||value.firstRenewalDays<1||value.firstRenewalDays>365||value.secondRenewalDays<1||value.secondRenewalDays>365||!"day".equals(value.billingInterval)||"ONE_TIME".equals(value.checkoutType)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"分阶段续费须设置两段 1–365 天的间隔，后续固定周期使用天，且不可选择一次性付款");
        if(value!=null&&value.initialPriceMinor!=null&&(value.initialPriceMinor<1||value.initialPriceMinor>1000000))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"首次订阅金额无效");
        if(value!=null && (value.displayPriceMinor!=null && (value.displayPriceMinor<1||value.displayPriceMinor>1000000)
            || !Arrays.asList("","day","week","month","year").contains(value.displayPriceUnit)
            || value.displayPriceMinor==null && !"".equals(value.displayPriceUnit)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"展示金额无效；请填写金额并选择展示单位，或全部留空沿用原展示");
        boolean once=value!=null && "ONE_TIME".equals(value.checkoutType);
        if(value==null||!Arrays.asList("DEFAULT","SUBSCRIPTION","ONE_TIME").contains(value.checkoutType)||(!once && !Product.validCycle(value.billingInterval,value.intervalCount)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"计费周期无效；请自定义不超过一年的周期");
        if("TIME".equals(value.kind)&&value.durationHours<1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请单独设置 VIP 权益时长，不能用扣款周期代替");
        if (value == null || !Arrays.asList("AUTO", "PRIMARY", "GIFT", "BONUS").contains(value.displayStage))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐展示位置无效");
        if(!id.matches("[a-z0-9-]{3,40}") || value.title==null || value.title.trim().isEmpty() || value.title.length()>80 || value.priceMinor<1 || value.priceMinor>1000000 || value.sortOrder<0 || value.sortOrder>10000 ||
            !("COINS".equals(value.kind) && value.coins>0 && value.coins<=1000000 && value.bonusCoins>=0 && value.bonusCoins<value.coins && value.durationHours==0 && !value.offerOnly || "TIME".equals(value.kind) && value.coins==0 && value.bonusCoins==0 && value.durationHours>0 && value.durationHours<=8760))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐参数无效");
        if(!createOnly && !jdbc.queryForList("SELECT id FROM nova_billing_product WHERE id=? AND deleted=TRUE FOR UPDATE",id).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"该套餐已删除，请使用新的套餐编号");
        String insert="INSERT INTO nova_billing_product(id,site_product_key,title,kind,price_minor,coins,bonus_coins,duration_hours,enabled,offer_only,sort_order,display_stage) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";
        if(!createOnly)insert+=" ON DUPLICATE KEY UPDATE title=VALUES(title),kind=VALUES(kind),price_minor=VALUES(price_minor),coins=VALUES(coins),bonus_coins=VALUES(bonus_coins),duration_hours=VALUES(duration_hours),enabled=VALUES(enabled),offer_only=VALUES(offer_only),sort_order=VALUES(sort_order),display_stage=VALUES(display_stage)";
        try {
            jdbc.update(insert,id,id,value.title.trim(),value.kind,value.priceMinor,value.coins,value.bonusCoins,value.durationHours,value.enabled,value.offerOnly,value.sortOrder,value.displayStage);
        } catch(org.springframework.dao.DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"本站已有此套餐编号或该编号已停用，请更换编号。原套餐未改动");
        }
        jdbc.update("UPDATE nova_billing_product SET checkout_type=?,billing_interval=?,interval_count=? WHERE id=?",value.checkoutType,once?"day":value.billingInterval,once?0:value.intervalCount,id);
        jdbc.update("UPDATE nova_billing_product SET display_price_minor=?,display_price_unit=? WHERE id=?",value.displayPriceMinor,value.displayPriceUnit,id);
        jdbc.update("UPDATE nova_billing_product SET initial_price_minor=? WHERE id=?",value.initialPriceMinor,id);
        jdbc.update("UPDATE nova_billing_product SET first_renewal_days=?,second_renewal_days=? WHERE id=?",value.firstRenewalDays,value.secondRenewalDays,id);
        if(value.priceDisplayMode!=null)jdbc.update("UPDATE nova_billing_product SET price_display_mode=? WHERE id=?",value.priceDisplayMode,id);
        if(value.priceDisplayStyle!=null)jdbc.update("UPDATE nova_billing_product SET price_display_style=? WHERE id=?",value.priceDisplayStyle,id);
    }
    /** Keep the product tombstone and all order/subscription snapshots; startup seeds cannot restore it. */
    @Override
    @Transactional
    public void deleteProduct(String id) {
        if(id==null||!id.matches("[a-z0-9-]{3,40}"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐编号无效");
        if(jdbc.queryForList("SELECT id FROM nova_billing_product WHERE id=? FOR UPDATE",id).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"套餐不存在");
        jdbc.update("UPDATE nova_billing_product SET enabled=FALSE,deleted=TRUE WHERE id=?",id);
    }
    /** 保存某部短剧的免费集数和单集金币价格；价格为 0 时整部免费。 */
    @Override
    public void savePricing(int dramaId,int freeEpisodes,int coinPrice) {
        catalog.get(dramaId);
        if(freeEpisodes<0||freeEpisodes>10000||coinPrice<0||coinPrice>100000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"短剧定价无效");
        jdbc.update("INSERT INTO nova_drama_pricing(drama_id,free_episodes,coin_price) VALUES (?,?,?) ON DUPLICATE KEY UPDATE free_episodes=VALUES(free_episodes),coin_price=VALUES(coin_price)",dramaId,freeEpisodes,coinPrice);
    }
    /** 查询全部套餐，含下架项目，以便后台管理。 */
    @Override
    public List<Map<String,Object>> adminProducts() { return jdbc.queryForList("SELECT * FROM nova_billing_product WHERE site_key=? AND deleted=FALSE ORDER BY sort_order,id",BillingSites.PRIMARY); }
    /** 追加不可重复的金币流水，与余额更新使用同一个事务。 */
    private void activity(String subject,String event,String content) { jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,?,?,?)",subject,event,content,utc(Instant.now())); }
    private void ledger(String subject,long delta,long balance,String kind,String ref,String description) {
        jdbc.update("INSERT INTO nova_coin_ledger(subject,delta,balance_after,kind,reference_id,description,created_at) VALUES (?,?,?,?,?,?,?)",subject,delta,balance,kind,ref,description,utc(Instant.now()));
    }
    /** 财务 DATETIME 统一存储 UTC 字段，不随部署机器或 JDBC 时区设置改变权益截止时间。 */
    private java.time.LocalDateTime utc(Instant value) { return java.time.LocalDateTime.ofInstant(value,java.time.ZoneOffset.UTC); }
    private Instant entitlementUntil(String subject,Instant prepaid) {
        return VipEntitlements.paidUntil(jdbc,subject,config.getMode().equals("stripe")?"live":"test",prepaid);
    }
    private Instant instant(Object value) {
        if(value==null) return null;
        if(value instanceof java.time.LocalDateTime) return ((java.time.LocalDateTime)value).toInstant(java.time.ZoneOffset.UTC);
        return ((java.sql.Timestamp)value).toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);
    }
    private int number(Map<String,Object> row,String key) { return ((Number)row.get(key)).intValue(); }
    /** 输出订单时统一日期格式，并标记未结算订单的过期状态。 */
    private Map<String,Object> orderView(Map<String,Object> row) {
        Instant expires=instant(row.get("expires_at"));
        if("PENDING".equals(row.get("status"))&&!expires.isAfter(Instant.now())) row.put("status","EXPIRED");
        for(String key:Arrays.asList("created_at","expires_at","paid_at")) { Instant value=instant(row.get(key));row.put(key,value==null?null:value.toString()); }
        return row;
    }
    /** 管理端套餐请求：coins 为到账总金币，bonusCoins 为其中赠送部分；付款请求不能改写权益。 */
    
}
