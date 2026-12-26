package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.config.StripeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.DependsOn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Checkout Sessions owns payment details; invoices, never browser assertions, grant subscription rights. */
@Service
@DependsOn("stripeSchemaInitializer")
public class StripeBillingServiceImpl implements StripeBillingService {
    @org.springframework.beans.factory.annotation.Autowired private PaymentFailureService paymentFailures;
    private static final String GUEST_EMAIL_DOMAIN = "@checkout.nova.invalid";
    private final JdbcTemplate jdbc; private final StripeClient api; private final StripeProperties config;
    private final TrafficService traffic; private final ObjectMapper json; private final String frontend;
    /** The deployment timestamps delimit subscriptions using the fixed renewal clock. */
    @Value("${app.stripe.renewal-clock-start-epoch:0}") private long renewalClockStartEpoch;
    @Value("${app.stripe.renewal-clock-end-epoch:9223372036854775807}") private long renewalClockEndEpoch;
    private final CheckoutGate checkoutGate=new CheckoutGate();
    private final TransactionTemplate checkoutCommit;
    private final CheckoutMetrics timings;
    public StripeBillingServiceImpl(CheckoutMetrics timings,PlatformTransactionManager tx,JdbcTemplate jdbc,StripeClient api,StripeProperties config,TrafficService traffic,ObjectMapper json,
            @Value("${app.frontend-url}") String frontend){
        this.timings=timings;
        checkoutCommit=new TransactionTemplate(tx);
        checkoutCommit.setIsolationLevel(Isolation.READ_COMMITTED.value());
        this.jdbc=jdbc;this.api=api;this.config=config;this.traffic=traffic;this.json=json;this.frontend=frontend;}
    private String env(){return com.shortdrama.config.DemoDataSourceContext.paymentEnvironment(config.isTest()?"test":"live");}
    private static String s(Map<String,Object> m,String k){Object v=m.get(k);return v==null?"":v.toString();}
    private static long n(Map<String,Object> m,String k){Object v=m.get(k);return v instanceof Number?((Number)v).longValue():0;}
    private static long renewal(Map<String,Object> order){return order.get("renewal_price_minor")==null?n(order,"price_minor"):n(order,"renewal_price_minor");}
    private static boolean phased(Map<String,Object> order){return n(order,"first_renewal_days")>0&&n(order,"second_renewal_days")>0;}
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object v){return v instanceof Map?(Map<String,Object>)v:Collections.emptyMap();}
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> list(Object v){return v instanceof List?(List<Map<String,Object>>)v:Collections.emptyList();}
    private static String id(Object v){return v instanceof Map?s(map(v),"id"):v==null?"":v.toString();}
    private static LocalDateTime now(){return LocalDateTime.now(ZoneOffset.UTC);}
    private static LocalDateTime date(long epoch){return LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch),ZoneOffset.UTC);}
    private static LocalDateTime time(Object value){return value instanceof LocalDateTime?(LocalDateTime)value:((java.sql.Timestamp)value).toLocalDateTime();}
    private static void require(boolean v,String message){if(!v)throw new ResponseStatusException(HttpStatus.CONFLICT,message);}
    private Map<String,Object> get(String path){return api.request("GET",path,Collections.emptyMap(),null);}
    private Map<String,Object> post(String path,Map<String,String> values,String key){return api.request("POST",path,values,key);}
    private static Map<String,String> form(String... values){Map<String,String> r=new LinkedHashMap<>();for(int i=0;i<values.length;i+=2)r.put(values[i],values[i+1]);return r;}
    @Override public boolean available(){return config.configured()&&Boolean.TRUE.equals(jdbc.queryForObject("SELECT enabled FROM nova_stripe_settings WHERE id=1",Boolean.class));}
    @Override public String publishableKey(){return config.getPublishableKey();}
    @Override public Map<String,Object> settings(){Map<String,Object> r=jdbc.queryForMap("SELECT * FROM nova_stripe_settings WHERE id=1");r.put("configured",config.configured());r.put("environment",env());r.put("mode",config.mode());return r;}
    @Override public void saveSettings(String type,boolean enabled){require(Arrays.asList("SUBSCRIPTION","ONE_TIME").contains(type),"Invalid checkout type.");jdbc.update("UPDATE nova_stripe_settings SET default_checkout_type=?,enabled=? WHERE id=1",type,enabled);}
    @Override public String checkoutType(Map<String,Object> product){String t=s(product,"checkout_type");return Arrays.asList("ONE_TIME","SUBSCRIPTION").contains(t)?t:jdbc.queryForObject("SELECT default_checkout_type FROM nova_stripe_settings WHERE id=1",String.class);}
    private void environment(Map<String,Object> value){require(value.get("livemode") instanceof Boolean && ((Boolean)value.get("livemode"))!=config.isTest(),"Stripe environment mismatch.");}
    private Map<String,Object> original(String orderId){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND mode=?",orderId,config.mode());
        require(!rows.isEmpty(),"Stripe order not found.");return rows.get(0);
    }
    /** Serialize account mutations before order/invoice locks, including browser/webhook races. */
    private Map<String,Object> lock(Map<String,Object> order){jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",order.get("subject"));return jdbc.queryForMap("SELECT * FROM nova_payment_order WHERE id=? FOR UPDATE",order.get("id"));}
    @Override public Map<String,Object> checkout(Map<String,Object> value){
        // The HTTP checkout endpoint suspends transactions. Internal callers already
        // in a transaction retain the original locking order and their rollback scope.
        if(TransactionSynchronizationManager.isActualTransactionActive())return prepareCheckout(value,null);
        try(CheckoutMetrics.Attempt attempt=timings.begin(api,config.isTest())){
            Map<String,Object> response=checkoutGate.run(s(value,"id"),()->prepareCheckout(value,attempt));
            attempt.succeeded();
            return response;
        }
    }

    private void pending(Map<String,Object> order, String subject){
        require(subject.equals(s(order,"subject"))&&config.mode().equals(s(order,"mode")),"Checkout owner changed.");
        require("PENDING".equals(order.get("status"))&&time(order.get("expires_at")).isAfter(now()),"Order is no longer pending.");
    }

    private Map<String,Object> prepareCheckout(Map<String,Object> value,CheckoutMetrics.Attempt timing){
        boolean joined=timing==null;
        StripeClient checkoutApi=joined?api:timing;
        String oid=s(value,"id"),subject=s(value,"subject");
        try(StripeAccountService.Scope accountScope=config.orderScope(oid,true)) {
        require(available(),"Stripe checkout is not configured.");
        Map<String,Object> initial=original(oid);
        Map<String,Object> order=joined?lock(initial):initial;
        pending(order,subject);
        boolean fresh=!joined||Integer.valueOf(Isolation.READ_COMMITTED.value()).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
        List<Map<String,Object>> existing=jdbc.queryForList("SELECT * FROM nova_stripe_checkout WHERE order_id=? AND environment=?"+(fresh?"":" FOR UPDATE"),oid,env());
        String expectedCustomer=existing.isEmpty()?"":s(existing.get(0),"customer_id");
        Map<String,Object> session;
        if(!existing.isEmpty())session=checkoutApi.request("GET","/v1/checkout/sessions/"+s(existing.get(0),"session_id"),
                Collections.singletonMap("expand[]","customer"),null);
        else{
            List<String> customers=config.accountCustomers(jdbc,subject,env());
            String customer;
            if(customers.isEmpty()){
                Map<String,Object> c=checkoutApi.request("POST","/v1/customers",form("metadata[origin]",config.getOrigin(),"metadata[account_ref]",hash(subject)),com.shortdrama.config.SiteWorkspaceContext.namespace("nova-customer-")+env()+"-"+hash(subject));environment(c);customer=s(c,"id");
                require(!customer.isEmpty(),"Stripe customer is unavailable.");
            }else customer=customers.get(0);
            expectedCustomer=customer;
            Map<String,String> f=form("ui_mode","custom","locale","en","mode","SUBSCRIPTION".equals(order.get("checkout_type"))?"subscription":"payment","customer",customer,
                "client_reference_id",oid,"metadata[order_id]",oid,"metadata[origin]",config.getOrigin(),
                "return_url",com.shortdrama.utils.FrontendOrigins.current(frontend).replaceAll("/$","")+"/?payment_order="+oid+"&payment_action=return",
                "line_items[0][price_data][currency]",s(order,"currency").toLowerCase(Locale.ROOT),
                "line_items[0][price_data][unit_amount]",s(order,"price_minor"),"line_items[0][price_data][product_data][name]",s(order,"title"),"line_items[0][quantity]","1",
                "payment_method_types[0]","card","expires_at",Long.toString(time(order.get("created_at")).toInstant(ZoneOffset.UTC).plusSeconds(3600).getEpochSecond()));
            // Disable Link sign-up for this checkout; Apple Pay and Google Pay still use card wallets.
            f.put("wallet_options[link][display]","never");
            if("SUBSCRIPTION".equals(order.get("checkout_type"))){
                long first=n(order,"price_minor"),repeat=renewal(order);
                f.put("line_items[0][price_data][unit_amount]",Long.toString(repeat));
                f.put("line_items[0][price_data][recurring][interval]",s(order,"billing_interval"));f.put("line_items[0][price_data][recurring][interval_count]",phased(order)?s(order,"first_renewal_days"):s(order,"interval_count"));
                f.put("subscription_data[metadata][order_id]",oid);f.put("subscription_data[metadata][origin]",config.getOrigin());
                if(first<repeat){
                    Map<String,Object> coupon=checkoutApi.request("POST","/v1/coupons",form("duration","once","amount_off",Long.toString(repeat-first),"currency",s(order,"currency").toLowerCase(Locale.ROOT),"max_redemptions","1","metadata[order_id]",oid,"metadata[origin]",config.getOrigin()),"nova-first-coupon-"+oid);
                    environment(coupon);require(n(coupon,"amount_off")==repeat-first&&"once".equals(s(coupon,"duration")),"Invalid initial-payment discount.");
                    f.put("discounts[0][coupon]",s(coupon,"id"));
                }else if(first>repeat){
                    f.put("line_items[1][price_data][currency]",s(order,"currency").toLowerCase(Locale.ROOT));
                    f.put("line_items[1][price_data][unit_amount]",Long.toString(first-repeat));
                    f.put("line_items[1][price_data][product_data][name]","Initial period adjustment: "+s(order,"title"));f.put("line_items[1][quantity]","1");
                }
            }else {f.put("payment_intent_data[metadata][order_id]",oid);f.put("payment_intent_data[metadata][origin]",config.getOrigin());}
            session=createCheckoutSession(checkoutApi,f,oid);environment(session);
        }
        environment(session);
        require("open".equals(session.get("status")),"Checkout is complete or expired. Check payment status before creating another order.");
        require(!s(session,"id").isEmpty()&&!expectedCustomer.isEmpty()&&expectedCustomer.equals(id(session.get("customer"))),
            "Checkout customer mismatch.");
        if(!existing.isEmpty())require(s(session,"id").equals(s(existing.get(0),"session_id")),"Checkout session mismatch.");
        if(session.containsKey("client_reference_id"))require(oid.equals(s(session,"client_reference_id")),"Checkout order mismatch.");
        Map<String,Object> response=new LinkedHashMap<>();response.put("action","stripe_elements");response.put("clientSecret",sessionSecret(session));response.put("publishableKey",config.getPublishableKey());response.put("test",config.isTest());
        List<Map<String,Object>> profiles=jdbc.queryForList("SELECT email,account_kind FROM nova_user WHERE subject=?",subject);
        Map<String,Object> profile=profiles.isEmpty()?Collections.emptyMap():profiles.get(0);
        String accountEmail=s(profile,"email");
        Object customer=session.get("customer");
        Map<String,Object> customerDetails=map(customer);
        if(customerDetails.isEmpty()&&!id(customer).isEmpty())customerDetails=checkoutApi.request("GET","/v1/customers/"+id(customer),Collections.emptyMap(),null);
        String lockedEmail=s(customerDetails,"email");
        if (BillingSites.PRIMARY.equals(BillingSites.current())) {
            if (lockedEmail.isEmpty() && accountEmail.isEmpty() && "GUEST".equals(profile.get("account_kind"))) {
                // Reserved domain keeps mail delivery disabled. The alias lives only in Stripe.
                String guestEmail="guest-"+hash(subject).substring(0,32)+GUEST_EMAIL_DOMAIN;
                lockedEmail=updateCustomerEmail(checkoutApi,id(customer),guestEmail);
            } else if (lockedEmail.endsWith(GUEST_EMAIL_DOMAIN) && !accountEmail.isEmpty() && !accountEmail.equals(lockedEmail)) {
                lockedEmail=updateCustomerEmail(checkoutApi,id(customer),accountEmail);
            }
        }
        response.put("email",lockedEmail.isEmpty()?accountEmail:lockedEmail);
        response.put("emailLocked",!lockedEmail.isEmpty());
        if(joined)commitCheckout(order,session,existing.isEmpty(),fresh);
        else timing.commit(()->checkoutCommit.execute(status->{commitCheckout(order,session,existing.isEmpty(),true);return null;}));
        return response;
    
        }
    }
    // The normal checkout path holds wallet/order locks only during this local commit.
    // Never expose a client secret before the payment mapping has been committed.
    private void commitCheckout(Map<String,Object> initial,Map<String,Object> session,boolean creating,boolean fresh){
        String oid=s(initial,"id"),subject=s(initial,"subject"),customer=id(session.get("customer"));
        Map<String,Object> current=lock(initial);
        pending(current,subject);
        for(String field:Arrays.asList("product_id","price_minor","currency","checkout_type","kind","coins","bonus_coins",
                "duration_hours","renewal_price_minor","billing_interval","interval_count","first_renewal_days","second_renewal_days"))
            require(Objects.equals(initial.get(field),current.get(field)),"Checkout order changed.");
        require(available(),"Stripe checkout is not configured.");
        List<Map<String,Object>> linked=jdbc.queryForList("SELECT * FROM nova_stripe_checkout WHERE order_id=? AND environment=?"+
            (fresh?"":" FOR UPDATE"),oid,env());
        if(!linked.isEmpty()){
            require(s(session,"id").equals(s(linked.get(0),"session_id"))&&customer.equals(s(linked.get(0),"customer_id")),
                "A different checkout is already linked.");
            return;
        }
        require(creating,"Checkout is no longer linked.");
        List<String> customers=config.accountCustomers(jdbc,subject,env());
        if(customers.isEmpty())config.accountCustomer(jdbc,subject,env(),customer);
        else require(customer.equals(customers.get(0)),"Checkout customer changed.");
        LocalDateTime expires=date(n(session,"expires_at"));
        require(expires.isAfter(now()),"Checkout is no longer open.");
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,?,?,?,?)",
            oid,s(session,"id"),customer,env(),now());
        jdbc.update("UPDATE nova_payment_order SET expires_at=? WHERE id=?",expires,oid);
    }

    private String updateCustomerEmail(StripeClient checkoutApi,String customerId,String email){
        require(!customerId.isEmpty(),"Stripe checkout customer is unavailable.");
        Map<String,Object> customer=checkoutApi.request("POST","/v1/customers/"+customerId,form("email",email),null);
        environment(customer);
        require(customerId.equals(s(customer,"id")) && email.equalsIgnoreCase(s(customer,"email")),"Stripe checkout email was not saved.");
        return s(customer,"email");
    }
    private Map<String,Object> createCheckoutSession(StripeClient checkoutApi,Map<String,String> values,String orderId){
        String key="nova-checkout-"+orderId;
        values.put("expand[]","customer");
        try {
            return checkoutApi.request("POST","/v1/checkout/sessions",values,key);
        } catch(StripeFailureException failure) {
            // A checkout created before rollout may still be cached under this key.
            if(!"idempotency_error".equals(failure.errorType))throw failure;
            values.remove("expand[]");
            return checkoutApi.request("POST","/v1/checkout/sessions",values,key);
        }
    }
    private String sessionSecret(Map<String,Object> session){String secret=s(session,"client_secret");require(secret.length()>20,"Checkout secret is unavailable.");return secret;}
    private Map<String,Object> checkoutLink(String oid){List<Map<String,Object>> r=jdbc.queryForList("SELECT * FROM nova_stripe_checkout WHERE order_id=? AND environment=?",oid,env());require(!r.isEmpty(),"Stripe checkout is not linked yet.");return r.get(0);}
    @Override @Transactional(isolation=Isolation.READ_COMMITTED) public void reconcile(Map<String,Object> value){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.orderScope(s(value,"id"),false)) {
        Map<String,Object> order=original(s(value,"id"));Map<String,Object> link=checkoutLink(s(order,"id"));
        Map<String,Object> session=get("/v1/checkout/sessions/"+s(link,"session_id"));environment(session);
        require(s(order,"id").equals(s(session,"client_reference_id"))&&s(order,"id").equals(s(map(session.get("metadata")),"order_id"))&&s(link,"customer_id").equals(id(session.get("customer"))),"Checkout does not match the order.");
        if(!"complete".equals(session.get("status"))||!"paid".equals(session.get("payment_status")))return;
        require(n(order,"price_minor")==n(session,"amount_total")&&s(order,"currency").equalsIgnoreCase(s(session,"currency")),"Checkout amount mismatch.");
        if("SUBSCRIPTION".equals(order.get("checkout_type"))){
            String sub=id(session.get("subscription"));Map<String,Object> subscription=get("/v1/subscriptions/"+sub);sync(subscription);
            // Checkout reconciliation always verifies its first payment. The clock bridge can
            // replace latest_invoice before a retry; it must not hide the paid initial invoice.
            String invoice=renewalClock(order,subscription)?id(session.get("invoice")):"";
            if(invoice.isEmpty())invoice=id(subscription.get("latest_invoice"));
            if(!invoice.isEmpty())invoice(get("/v1/invoices/"+invoice));
        }else{
            Map<String,Object> pi=get("/v1/payment_intents/"+id(session.get("payment_intent")));environment(pi);
            require("succeeded".equals(pi.get("status"))&&n(pi,"amount_received")==n(order,"price_minor")&&s(order,"currency").equalsIgnoreCase(s(pi,"currency"))&&s(link,"customer_id").equals(id(pi.get("customer")))&&s(order,"id").equals(s(map(pi.get("metadata")),"order_id")),"Payment verification failed.");
            settle(order,s(pi,"id"),null,null);
        }
    
        }
    }
    private Map<String,Object> sync(Map<String,Object> sub){
        environment(sub);String oid=s(map(sub.get("metadata")),"order_id");Map<String,Object> order=original(oid),link=checkoutLink(oid);lock(order);
        require(config.getOrigin().equals(s(map(sub.get("metadata")),"origin"))&&"SUBSCRIPTION".equals(order.get("checkout_type"))&&s(link,"customer_id").equals(id(sub.get("customer"))),"Subscription does not belong to this checkout.");
        String sid=s(sub,"id");require(s(link,"subscription_id").isEmpty()||sid.equals(s(link,"subscription_id")),"Subscription association mismatch.");
        jdbc.update("UPDATE nova_stripe_checkout SET subscription_id=? WHERE order_id=?",sid,oid);
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,updated_at) VALUES (?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE status=VALUES(status),cancel_at_period_end=VALUES(cancel_at_period_end),updated_at=VALUES(updated_at)",sid,oid,order.get("subject"),link.get("customer_id"),env(),s(sub,"status"),Boolean.TRUE.equals(sub.get("cancel_at_period_end")),now());
        return order;
    }
    private Map<String,Object> linePrice(Map<String,Object> line){
        Map<String,Object> price=map(line.get("price"));return price.isEmpty()?get("/v1/prices/"+id(map(map(line.get("pricing")).get("price_details")).get("price"))):price;
    }
    private boolean renewalClock(Map<String,Object> order,Map<String,Object> sub){
        long start=n(sub,"start_date");
        return renewalClockStartEpoch>0&&start>=renewalClockStartEpoch&&start<renewalClockEndEpoch&&phased(order);
    }
    /** First 08:00 UTC (16:00 Asia/Shanghai) not earlier than the purchased first interval. */
    private long firstRenewal(Map<String,Object> order,Map<String,Object> sub){
        long raw=n(sub,"start_date")+n(order,"first_renewal_days")*86400L;
        if(!renewalClock(order,sub))return raw;
        long aligned=Math.floorDiv(raw-28800L,86400L)*86400L+28800L;
        return aligned<raw?aligned+86400L:aligned;
    }
    private long phaseDays(Map<String,Object> order,Map<String,Object> sub,Map<String,Object> line,boolean initial){
        long anchor=n(sub,"start_date"),start=n(map(line.get("period")),"start"),end=n(map(line.get("period")),"end");
        long first=n(order,"first_renewal_days"),second=n(order,"second_renewal_days"),fixed=n(order,"interval_count"),days;
        require(anchor>0&&"day".equals(s(order,"billing_interval"))&&fixed>0,"Invalid phased subscription snapshot.");
        if(initial){require(start==anchor,"Initial invoice does not start at subscription creation.");days=first;}
        else if(start==firstRenewal(order,sub))days=second;
        else {long offset=start-firstRenewal(order,sub)-second*86400L;require(offset>=0&&offset%(fixed*86400L)==0,"Invoice is outside the purchased renewal schedule.");days=fixed;}
        require(end==start+days*86400L,"Invoice period does not match the purchased renewal schedule.");return days;
    }
    /** Stripe executes all phases. No local timer or browser action is needed for renewals. */
    private void ensureSchedule(Map<String,Object> order,Map<String,Object> sub){
        if(!phased(order))return;
        String oid=s(order,"id"),sid=s(sub,"id");Map<String,Object> link=checkoutLink(oid);
        if(!s(link,"schedule_id").isEmpty()||Boolean.TRUE.equals(sub.get("cancel_at_period_end"))||"canceled".equals(sub.get("status")))return;
        Map<String,Object> schedule;
        if(id(sub.get("schedule")).isEmpty())schedule=post("/v1/subscription_schedules",form("from_subscription",sid),"nova-schedule-create-"+oid);
        else {schedule=get("/v1/subscription_schedules/"+id(sub.get("schedule")));if(!oid.equals(s(map(schedule.get("metadata")),"order_id"))){Map<String,Object> created=post("/v1/subscription_schedules",form("from_subscription",sid),"nova-schedule-create-"+oid);require(id(schedule).equals(id(created)),"An unrelated Stripe schedule is already attached.");}}
        environment(schedule);String scheduleId=s(schedule,"id");
        require(sid.equals(id(schedule.get("subscription")))&&"active".equals(s(schedule,"status")),"Invalid attached Stripe schedule.");
        List<Map<String,Object>> items=list(map(sub.get("items")).get("data"));require(items.size()==1,"Unexpected subscription items.");
        Map<String,Object> price=map(items.get(0).get("price"));String initialPrice=id(price),product=id(price.get("product"));
        long start=n(sub,"start_date"),firstEnd=firstRenewal(order,sub);boolean clock=renewalClock(order,sub);
        require(start>0&&n(map(schedule.get("current_phase")),"start_date")==start&&!initialPrice.isEmpty()&&!product.isEmpty(),"Unexpected schedule start.");
        String secondPrice=phasePrice(order,product,n(order,"second_renewal_days"),"second"),fixedPrice=phasePrice(order,product,n(order,"interval_count"),"fixed");
        Map<String,String> values=form("end_behavior","release","proration_behavior","none","metadata[order_id]",oid,"metadata[origin]",config.getOrigin(),
            "phases[0][start_date]",Long.toString(start),"phases[0][end_date]",Long.toString(firstEnd),
            "phases[1][start_date]",Long.toString(firstEnd),"phases[1][end_date]",Long.toString(firstEnd+n(order,"second_renewal_days")*86400L),"phases[2][start_date]",Long.toString(firstEnd+n(order,"second_renewal_days")*86400L),"phases[2][end_date]",Long.toString(firstEnd+(n(order,"second_renewal_days")+n(order,"interval_count"))*86400L));
        String[] prices={initialPrice,secondPrice,fixedPrice};
        for(int i=0;i<3;i++){String prefix="phases["+i+"]";values.put(prefix+"[items][0][price]",prices[i]);values.put(prefix+"[items][0][quantity]","1");values.put(prefix+"[discounts]","");values.put(prefix+"[proration_behavior]","none");values.put(prefix+"[metadata][order_id]",oid);values.put(prefix+"[metadata][origin]",config.getOrigin());}
        // The initial invoice is already paid. A zero-cost bridge prevents an earlier renewal
        // at the original three-day timestamp; later phases bill their full price at 08:00 UTC.
        if(clock){values.put("phases[0][trial]","true");values.put("phases[1][billing_cycle_anchor]","phase_start");values.put("phases[2][billing_cycle_anchor]","phase_start");}
        Map<String,Object> saved=post("/v1/subscription_schedules/"+scheduleId,values,"nova-schedule-configure-"+oid);environment(saved);
        require(sid.equals(id(saved.get("subscription")))&&oid.equals(s(map(saved.get("metadata")),"order_id")),"Schedule association mismatch.");
        List<Map<String,Object>> phases=list(saved.get("phases"));require(phases.size()==3,"Unexpected schedule phases.");
        long boundary=start;long[] days={n(order,"first_renewal_days"),n(order,"second_renewal_days"),n(order,"interval_count")};
        if(clock){require(n(phases.get(0),"trial_end")==firstEnd,"Stripe renewal bridge mismatch.");for(int i=1;i<3;i++)require("phase_start".equals(s(phases.get(i),"billing_cycle_anchor")),"Stripe renewal clock mismatch.");}
        for(int i=0;i<3;i++){long end=i==0?firstEnd:boundary+days[i]*86400L;Map<String,Object> phase=phases.get(i);List<Map<String,Object>> lines=list(phase.get("items"));require(n(phase,"start_date")==boundary&&n(phase,"end_date")==end&&lines.size()==1&&prices[i].equals(id(lines.get(0).get("price")))&&n(lines.get(0),"quantity")==1,"Stripe phase does not match the order snapshot.");boundary=end;}
        jdbc.update("UPDATE nova_stripe_checkout SET schedule_id=? WHERE order_id=?",scheduleId,oid);
    }
    private String phasePrice(Map<String,Object> order,String product,long days,String stage){
        Map<String,Object> price=post("/v1/prices",form("product",product,"currency",s(order,"currency").toLowerCase(Locale.ROOT),"unit_amount",Long.toString(renewal(order)),"recurring[interval]","day","recurring[interval_count]",Long.toString(days),"metadata[order_id]",s(order,"id")),"nova-phase-price-"+stage+"-"+s(order,"id"));
        environment(price);require(n(price,"unit_amount")==renewal(order)&&"day".equals(s(map(price.get("recurring")),"interval"))&&days==n(map(price.get("recurring")),"interval_count"),"Invalid phase price.");return s(price,"id");
    }
    /** A bridge begins when Stripe applies the trial, a few seconds after subscription creation. */
    private void verifyBridgePeriod(Map<String,Object> order,Map<String,Object> sub,Map<String,Object> item){
        Map<String,Object> period=map(item.get("period"));
        long anchor=n(sub,"start_date"),start=n(period,"start"),end=firstRenewal(order,sub);
        require(n(item,"amount")==0&&n(item,"quantity")==1&&start>=anchor&&start<end&&n(period,"end")==end&&!Boolean.TRUE.equals(item.get("proration"))&&!Boolean.TRUE.equals(map(map(item.get("parent")).get("subscription_item_details")).get("proration")),"Invalid renewal bridge period.");
        String scheduleId=s(checkoutLink(s(order,"id")),"schedule_id");
        require(scheduleId.matches("sub_sched_[A-Za-z0-9]+"),"Renewal bridge schedule is not linked.");
        Map<String,Object> schedule=get("/v1/subscription_schedules/"+scheduleId);environment(schedule);
        String subscription=s(sub,"id");Map<String,Object> metadata=map(schedule.get("metadata"));
        require(scheduleId.equals(id(schedule))&&(subscription.equals(id(schedule.get("subscription")))||subscription.equals(id(schedule.get("released_subscription"))))&&s(order,"id").equals(s(metadata,"order_id"))&&config.getOrigin().equals(s(metadata,"origin")),"Renewal bridge schedule association mismatch.");
        List<Map<String,Object>> phases=list(schedule.get("phases"));
        require(phases.size()==3,"Unexpected renewal bridge schedule phases.");
        Map<String,Object> first=phases.get(0);
        require(n(first,"start_date")==anchor&&n(first,"end_date")==end&&n(first,"trial_end")==end,"Renewal bridge does not match the verified trial phase.");
    }
    /** Verify initial-only adjustment and subsequent full renewal invoices against immutable order amounts. */
    private void invoice(Map<String,Object> invoice){
        environment(invoice);String sid=id(invoice.get("subscription"));if(sid.isEmpty())sid=id(map(map(invoice.get("parent")).get("subscription_details")).get("subscription"));
        if(sid.isEmpty())return;
        Map<String,Object> sub=get("/v1/subscriptions/"+sid);if(!config.getOrigin().equals(s(map(sub.get("metadata")),"origin")))return;
        Map<String,Object> original=sync(sub);Map<String,Object> order=lock(original);
        String iid=s(invoice,"id"),reason=s(invoice,"billing_reason");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE id=?",Integer.class,iid)>0)return;
        require("paid".equals(invoice.get("status"))&&!Boolean.FALSE.equals(invoice.get("paid"))&&!Boolean.TRUE.equals(invoice.get("paid_out_of_band")),"Invoice has not been paid through Stripe.");
        if(renewalClock(order,sub)&&"subscription_update".equals(reason)&&n(invoice,"amount_due")==0&&n(invoice,"amount_paid")==0&&n(invoice,"total")==0){
            // Stripe emits a paid zero-value invoice for the bridge. Verify it but never grant
            // coins/VIP or record it as a renewal purchase.
            List<Map<String,Object>> bridge=list(map(invoice.get("lines")).get("data"));
            require("PAID".equals(order.get("status")),"Initial subscription payment has not been reconciled yet.");
            require(s(checkoutLink(s(order,"id")),"customer_id").equals(id(invoice.get("customer")))&&s(order,"currency").equalsIgnoreCase(s(invoice,"currency"))&&bridge.size()==1&&!Boolean.TRUE.equals(map(invoice.get("lines")).get("has_more")),"Invalid renewal bridge invoice.");
            verifyBridgePeriod(order,sub,bridge.get(0));
            return;
        }
        require(Arrays.asList("subscription_create","subscription_cycle").contains(reason)||phased(order)&&"subscription_update".equals(reason),"Unsupported subscription invoice reason.");
        boolean initial="subscription_create".equals(reason);long repeat=renewal(order),first=n(order,"price_minor"),expected=initial?first:repeat;
        long recoveredCredit=RenewalRecoveryAmounts.verifiedCredit(jdbc,api,config,invoice,order);
        require(s(checkoutLink(s(order,"id")),"customer_id").equals(id(invoice.get("customer")))&&n(invoice,"amount_paid")==expected-recoveredCredit&&n(invoice,"amount_due")==expected-recoveredCredit&&n(invoice,"total")==expected&&s(order,"currency").equalsIgnoreCase(s(invoice,"currency")),"Invoice amount or customer mismatch.");
        List<Map<String,Object>> lines=list(map(invoice.get("lines")).get("data"));require(lines.size()==(initial&&first>repeat?2:1)&&!Boolean.TRUE.equals(map(invoice.get("lines")).get("has_more")),"Unexpected invoice lines.");
        Map<String,Object> line=null;long discounts=0;int adjustments=0;
        for(Map<String,Object> item:lines){
            Map<String,Object> price=linePrice(item),recurring=map(price.get("recurring"));
            require(!Boolean.TRUE.equals(item.get("proration"))&&!Boolean.TRUE.equals(map(map(item.get("parent")).get("subscription_item_details")).get("proration"))&&n(item,"quantity")==1&&s(order,"currency").equalsIgnoreCase(s(price,"currency")),"Invalid invoice line.");
            for(Map<String,Object> discount:list(item.get("discount_amounts")))discounts+=n(discount,"amount");
            if(!recurring.isEmpty()){
                long count=phased(order)?phaseDays(order,sub,item,initial):n(order,"interval_count");
                require(line==null&&n(item,"amount")==repeat&&n(price,"unit_amount")==repeat&&s(order,"billing_interval").equals(s(recurring,"interval"))&&count==n(recurring,"interval_count"),"Invoice line does not match the purchased plan.");line=item;
            }else{
                require(initial&&first>repeat&&n(item,"amount")==first-repeat&&n(price,"unit_amount")==first-repeat,"Unexpected initial adjustment.");adjustments++;
            }
        }
        require(line!=null&&adjustments==(initial&&first>repeat?1:0)&&discounts==(initial?Math.max(0,repeat-first):0),"Invoice discount or renewal line mismatch.");
        long end=n(map(line.get("period")),"end");require(end>n(map(line.get("period")),"start")&&end>0,"Invalid invoice period.");
        if(!initial){
            require("PAID".equals(order.get("status")),"Initial subscription payment has not been reconciled yet.");
            String renewal=UUID.randomUUID().toString().replace("-","");
            jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,bonus_coins,duration_hours,mode,created_at,expires_at,checkout_type,billing_interval,interval_count,charge_type,renewal_price_minor,first_renewal_days,second_renewal_days,vip_entitlement_mode) SELECT ?,subject,?,product_id,title,kind,COALESCE(renewal_price_minor,price_minor),currency,coins,bonus_coins,duration_hours,mode,?,?,checkout_type,billing_interval,interval_count,'RENEWAL',renewal_price_minor,first_renewal_days,second_renewal_days,vip_entitlement_mode FROM nova_payment_order WHERE id=?",renewal,iid,now(),now(),order.get("id"));
            jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) SELECT ?,visit_id,? FROM nova_ad_order WHERE order_id=?",renewal,now(),order.get("id"));
            order=original(renewal);
            if(recoveredCredit>0){jdbc.update("UPDATE nova_payment_order SET price_minor=? WHERE id=?",expected-recoveredCredit,renewal);order=original(renewal);}
        }
        if(initial)ensureSchedule(order,sub);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,?,?,?)",iid,sid,order.get("id"),reason,date(end),now());
        settle(order,iid,date(end),sid);
        jdbc.update("UPDATE nova_stripe_subscription SET period_end=GREATEST(COALESCE(period_end,?),?) WHERE id=?",date(end),date(end),sid);
    }
    @Override @Transactional(isolation=Isolation.READ_COMMITTED) public void reconcileInvoice(String invoiceId){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.invoiceScope(invoiceId)) {
        require(invoiceId!=null&&invoiceId.matches("in_[A-Za-z0-9]+"),"Invalid invoice.");
        invoice(get("/v1/invoices/"+invoiceId));
    
        }
    }
    private void settle(Map<String,Object> value,String ref,LocalDateTime end,String subscriptionId){
        Map<String,Object> order=lock(value);if("PAID".equals(order.get("status")))return;
        // A verified late Stripe success remains payable even if the local pending timer elapsed.
        require("PENDING".equals(order.get("status")),"Paid Stripe order was locally cancelled; manual reconciliation required.");
        String oid=s(order,"id"),subject=s(order,"subject");
        if("COINS".equals(order.get("kind"))){
            jdbc.update("UPDATE nova_wallet SET coins=coins+? WHERE subject=?",order.get("coins"),subject);
            jdbc.update("INSERT INTO nova_coin_ledger(subject,delta,balance_after,kind,reference_id,description,created_at) SELECT subject,?,coins,'RECHARGE',?,?,? FROM nova_wallet WHERE subject=?",order.get("coins"),oid,(config.isTest()?"Stripe test: ":"Stripe: ")+s(order,"title"),now(),subject);
        }else if(end==null||"FIXED_DURATION".equals(order.get("vip_entitlement_mode"))){
            // The wallet lock serializes grants across subscriptions and one-time passes.
            // Only a verified paid invoice reaches this branch; status webhooks never grant access.
            require((end==null||subscriptionId!=null)&&n(order,"duration_hours")>0&&n(order,"duration_hours")<=8760,"Invalid VIP entitlement snapshot.");
            Object prepaid=jdbc.queryForMap("SELECT subscription_until FROM nova_wallet WHERE subject=? FOR UPDATE",subject).get("subscription_until");
            Instant until=VipEntitlements.paidUntil(jdbc,subject,env(),prepaid==null?null:VipEntitlements.utc(prepaid));
            Instant start=Instant.now();if(until!=null&&until.isAfter(start))start=until;
            LocalDateTime granted=LocalDateTime.ofInstant(start.plusSeconds(n(order,"duration_hours")*3600L),ZoneOffset.UTC);
            if(end==null)jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=?",granted,subject);
            else require(jdbc.update("UPDATE nova_stripe_subscription SET entitlement_until=? WHERE id=? AND subject=? AND environment=?",granted,subscriptionId,subject,env())==1,"VIP subscription is not linked.");
        }
        jdbc.update("UPDATE nova_payment_order SET status='PAID',provider_ref=?,paid_at=? WHERE id=?",ref,now(),oid);
        jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'PAYMENT',?,?)",subject,oid,now());
        traffic.orderPaid(oid);
    }
    @Override @Transactional public void expire(Map<String,Object> order){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.orderScope(s(order,"id"),false)) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_stripe_checkout WHERE order_id=? AND environment=?",order.get("id"),env());
        if(rows.isEmpty()){
            // Serialize the no-session cancel with checkoutCommit. A concurrently
            // linked session must be explicitly expired, never silently orphaned.
            jdbc.queryForMap("SELECT id FROM nova_payment_order WHERE id=? FOR UPDATE",order.get("id"));
            rows=jdbc.queryForList("SELECT * FROM nova_stripe_checkout WHERE order_id=? AND environment=? FOR UPDATE",order.get("id"),env());
            if(rows.isEmpty())return;
        }
        String path="/v1/checkout/sessions/"+s(rows.get(0),"session_id");Map<String,Object> session=get(path);environment(session);
        if("open".equals(session.get("status")))post(path+"/expire",Collections.emptyMap(),"nova-expire-"+order.get("id"));
        else require("expired".equals(session.get("status")),"Payment is being processed. Check payment status instead of cancelling.");
    
        }
    }
    @Override @Transactional(isolation=Isolation.READ_COMMITTED) public void webhook(byte[] payload,String signature){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.webhookScope(payload,signature)) {
        require(payload.length<=1048576,"Webhook is too large.");verify(payload,signature);
        Map<String,Object> event;try{event=json.readValue(payload,Map.class);}catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid webhook JSON.");}
        environment(event);String eid=s(event,"id"),type=s(event,"type");require(eid.matches("evt_[A-Za-z0-9]+"),"Invalid event ID.");
        paymentFailures.webhook(event);
        // This insert locks concurrent deliveries; failure anywhere rolls back the receipt and all rights.
        if(jdbc.update("INSERT IGNORE INTO nova_stripe_event(id,event_type,processed_at) VALUES (?,?,?)",eid,type,now())==0)return;
        Map<String,Object> object=map(map(event.get("data")).get("object"));
        if("invoice.paid".equals(type))invoice(get("/v1/invoices/"+s(object,"id")));
        else if(type.startsWith("customer.subscription.")){
            Map<String,Object> sub=get("/v1/subscriptions/"+s(object,"id"));if(config.getOrigin().equals(s(map(sub.get("metadata")),"origin")))sync(sub);
        }else if(type.equals("checkout.session.completed")||type.equals("checkout.session.async_payment_succeeded")){
            List<String> orders=jdbc.queryForList("SELECT order_id FROM nova_stripe_checkout WHERE session_id=? AND environment=?",String.class,s(object,"id"),env());
            if(orders.isEmpty()){require(!config.getOrigin().equals(s(map(object.get("metadata")),"origin")),"Checkout link not committed yet; retry.");return;}
            reconcile(original(orders.get(0)));
        }
    
        }
    }
    /** Signature is computed on untouched bytes, with timestamp tolerance and all v1 candidates. */
    public void verify(byte[] payload,String header){
        try{
            if(header==null||!config.getWebhookSecret().startsWith("whsec_"))throw new IllegalArgumentException();
            String t=null;List<String> signatures=new ArrayList<>();for(String p:header.split(",")){String[] kv=p.trim().split("=",2);if(kv.length==2){if("t".equals(kv[0]))t=kv[1];if("v1".equals(kv[0]))signatures.add(kv[1]);}}
            if(t==null||Math.abs(Instant.now().getEpochSecond()-Long.parseLong(t))>300)throw new IllegalArgumentException();
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(config.getWebhookSecret().getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((t+".").getBytes(StandardCharsets.UTF_8));byte[] expected=mac.doFinal(payload);
            for(String sig:signatures)if(sig.matches("[a-f0-9]{64}")){byte[] actual=new byte[32];for(int i=0;i<32;i++)actual[i]=(byte)Integer.parseInt(sig.substring(i*2,i*2+2),16);if(MessageDigest.isEqual(expected,actual))return;}
        }catch(Exception ignored){}
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid Stripe signature.");
    }
    @Override public Map<String,Object> subscriptions(String subject,int page,int size,String query,String status){
        require(page>=1&&page<=100000&&size>=1&&size<=100&&query!=null&&query.length()<=255,"Invalid subscription query.");
        require(status.isEmpty()||Arrays.asList("active","canceled","incomplete","incomplete_expired","past_due","trialing","unpaid","paused").contains(status),"Invalid subscription status.");
        String base=" FROM nova_stripe_subscription s JOIN nova_payment_order o ON o.id=s.order_id WHERE s.environment=? AND (? IS NULL OR s.subject=?) AND (?='' OR s.status=?) AND (s.id LIKE ? OR s.subject LIKE ? OR o.title LIKE ?)";
        String q="%"+query.trim()+"%";Object[] args={env(),subject,subject,status,status,q,q,q};long total=jdbc.queryForObject("SELECT COUNT(*)"+base,Long.class,args);
        page=Math.min(page,Math.max(1,(int)((total+size-1)/size)));List<Object> values=new ArrayList<>(Arrays.asList(args));values.add(size);values.add((page-1)*size);
        List<Map<String,Object>> items=jdbc.queryForList("SELECT s.id,s.subject,s.status,s.period_end,s.cancel_at_period_end,s.updated_at,o.title,o.kind,o.duration_hours,o.vip_entitlement_mode,CASE WHEN o.vip_entitlement_mode='FIXED_DURATION' THEN s.entitlement_until ELSE s.period_end END AS access_until,o.price_minor AS initial_price_minor,COALESCE(o.renewal_price_minor,o.price_minor) AS price_minor,o.currency,o.billing_interval,o.interval_count,o.first_renewal_days,o.second_renewal_days"+base+" ORDER BY s.updated_at DESC,s.id LIMIT ? OFFSET ?",values.toArray());
        for(Map<String,Object> r:items)for(String k:Arrays.asList("period_end","access_until","updated_at"))if(r.get(k)!=null)r.put(k,time(r.get(k)).toInstant(ZoneOffset.UTC).toString());
        Map<String,Object> result=new LinkedHashMap<>();result.put("items",items);result.put("total",total);result.put("page",page);result.put("size",size);return result;
    }
    @Override @Transactional public void cancelSubscription(String subject,String sid){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.subscriptionScope(sid)) {
        require(sid!=null&&sid.matches("sub_[A-Za-z0-9]+"),"Invalid subscription.");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_stripe_subscription WHERE id=? AND environment=? AND (? IS NULL OR subject=?)",sid,env(),subject,subject);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Subscription not found.");
        Map<String,Object> current=get("/v1/subscriptions/"+sid);environment(current);
        String schedule=id(current.get("schedule"));
        if(!schedule.isEmpty()&&!"canceled".equals(current.get("status"))){Map<String,Object> linked=checkoutLink(s(rows.get(0),"order_id"));require(schedule.equals(s(linked,"schedule_id")),"Unrecognized subscription schedule.");post("/v1/subscription_schedules/"+schedule+"/release",form("preserve_cancel_date","true"),"nova-schedule-release-"+sid);}
        if(!"canceled".equals(current.get("status")))current=post("/v1/subscriptions/"+sid,form("cancel_at_period_end","true"),null);
        sync(current);
    
        }
    }
    private static String hash(String v){try{byte[] digest=MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte n:digest)b.append(String.format("%02x",n&255));return b.toString();}catch(Exception e){throw new IllegalStateException(e);}}
}
