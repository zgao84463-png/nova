package com.shortdrama.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.PaymentDeadlockRetry;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Verify raw-body signature before choosing a database; dispatch once to the owning checkout. */
@Service
public class SiteWebhookServiceImpl implements SiteWebhookService {
    private final JdbcTemplate jdbc;private final StripeProperties config;private final StripeBillingService stripe;private final ObjectMapper json;
    public SiteWebhookServiceImpl(JdbcTemplate jdbc,StripeProperties config,StripeBillingService stripe,ObjectMapper json){this.jdbc=jdbc;this.config=config;this.stripe=stripe;this.json=json;}
    private static Map<String,Object> map(Object value){return value instanceof Map?(Map<String,Object>)value:Collections.emptyMap();}
    private static String id(Object value){return Objects.toString(value instanceof Map?map(value).get("id"):value,"");}
    private void deliver(byte[] payload,String signature) {
        // Keep the selected site and account scope, but start a fresh event transaction.
        PaymentDeadlockRetry.run(()->{stripe.webhook(payload,signature);return null;});
    }
    public void receive(byte[] payload,String signature){
        if(!SiteWorkspaceContext.enabled()){deliver(payload,signature);return;}
        if(payload.length>1048576)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Webhook is too large");
        try(StripeAccountService.Scope signed=config.webhookScope(payload,signature)) {
            config.getSecretKey(); // Retain the verified profile scope while inspecting only safe event identifiers.
            stripe.verify(payload,signature);
            Map<String,Object> event;
            try{event=json.readValue(payload,Map.class);}catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid webhook JSON");}
            Map<String,Object> object=map(map(event.get("data")).get("object"));
            String oid=Objects.toString(map(object.get("metadata")).get("order_id"),Objects.toString(object.get("client_reference_id"),""));
            Map<String,Object> details=map(map(object.get("parent")).get("subscription_details"));
            if(oid.isEmpty())oid=Objects.toString(map(details.get("metadata")).get("order_id"),"");
            if(oid.isEmpty())oid=Objects.toString(map(map(object.get("subscription_details")).get("metadata")).get("order_id"),"");
            String objectId=id(object),sid=id(object.get("subscription"));
            if(sid.isEmpty())sid=id(map(map(object.get("parent")).get("subscription_details")).get("subscription"));
            if(objectId.startsWith("sub_"))sid=objectId;
            String invoice=objectId.startsWith("in_")?objectId:id(object.get("invoice"));
            String payment=objectId.startsWith("pi_")?objectId:id(object.get("payment_intent"));
            List<String> owners=new ArrayList<>();
            for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
                boolean found=oid.matches("[a-fA-F0-9]{32}")&&jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE id=?",Integer.class,oid)>0;
                if(!found&&!sid.isEmpty())found=jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE subscription_id=?",Integer.class,sid)>0;
                if(!found&&objectId.startsWith("cs_"))found=jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE session_id=?",Integer.class,objectId)>0;
                if(!found&&invoice.matches("in_[A-Za-z0-9]+"))found=jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE id=?",Integer.class,invoice)>0;
                if(!found&&payment.matches("pi_[A-Za-z0-9]+"))found=jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure WHERE payment_intent_id=?",Integer.class,payment)>0||jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_direct_payment WHERE payment_intent_id=?",Integer.class,payment)>0;
                if(found)owners.add(site);
            }
            if(owners.size()>1)throw new ResponseStatusException(HttpStatus.CONFLICT,"Webhook has multiple website owners");
            if(owners.isEmpty()){
                String origin=Objects.toString(map(object.get("metadata")).get("origin"),Objects.toString(map(details.get("metadata")).get("origin"),""));
                for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)){
                    if(config.getOrigin().equals(origin))throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Website checkout not committed yet; retry delivery");
                }
                return;
            }
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(owners.get(0))){deliver(payload,signature);}
        }
    }
}
