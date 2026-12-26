package com.shortdrama.service.impl;
import com.shortdrama.service.StripeClient;
import com.shortdrama.service.PaymentFailureService;
import com.shortdrama.service.StripeFailureException;
import com.shortdrama.service.StripeFailureReasons;
import com.shortdrama.config.StripeProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.*;
import org.springframework.web.client.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.server.ResponseStatusException;

/** Fixed Stripe endpoint, bounded timeouts, no request/response credential logging. */
@Service
public class StripeClientImpl implements StripeClient {
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private PaymentFailureService paymentFailures;
    private final StripeProperties config;private final ObjectMapper json;private final RestTemplate http;
    public StripeClientImpl(StripeProperties config,ObjectMapper json){
        this.config=config;this.json=json;SimpleClientHttpRequestFactory f=new SimpleClientHttpRequestFactory();f.setConnectTimeout(10000);f.setReadTimeout(20000);http=new RestTemplate(f);
    }
    @Override public Map<String,Object> request(String method,String path,Map<String,String> values,String key){
        if(!("GET".equals(method) && path.matches("/v1/disputes[?]limit=100(&expand%5B%5D=data[.]charge)?(&starting_after=[A-Za-z0-9_]{1,128})?"))
                &&!("GET".equals(method) && path.matches("/v1/invoice_payments[?]payment%5Btype%5D=payment_intent&payment%5Bpayment_intent%5D=pi_[A-Za-z0-9_]+&limit=2"))
                &&!path.matches("/v1/(customers|subscriptions|subscription_schedules|invoices|prices|coupons|payment_intents|checkout/sessions)(/[A-Za-z0-9_]+)?(/(expire|release))?")&&!path.matches("/v1/invoices/in_[A-Za-z0-9]+\\?expand\\[\\]=payments.data.payment.payment_intent")
                &&!("POST".equals(method)&&path.matches("/v1/invoices/in_[A-Za-z0-9]+/pay"))
                &&!("POST".equals(method)&&path.matches("/v1/invoices/in_[A-Za-z0-9]+/attach_payment"))
                &&!("POST".equals(method)&&path.matches("/v1/payment_intents/pi_[A-Za-z0-9]+/confirm"))
                &&!("GET".equals(method)&&path.matches("/v1/(charges/ch_|payment_methods/pm_)[A-Za-z0-9]+"))
                &&!("POST".equals(method)&&"/v1/credit_notes".equals(path))
                &&!("GET".equals(method)&&path.matches("/v1/credit_notes/cn_[A-Za-z0-9]+")))throw new IllegalArgumentException("Invalid Stripe API path");
        HttpHeaders headers=new HttpHeaders();headers.setBearerAuth(config.getSecretKey());headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.set("Stripe-Version",config.getApiVersion());if(key!=null&&!key.isEmpty())headers.set("Idempotency-Key",key);
        MultiValueMap<String,String> form=new LinkedMultiValueMap<>();
        String url="https://api.stripe.com"+path;
        if("GET".equals(method)&&path.matches("/v1/checkout/sessions/cs_[A-Za-z0-9_]+")
                &&Collections.singletonMap("expand[]","customer").equals(values)){
            url+="?expand%5B%5D=customer";
        }else if(values!=null){
            values.forEach(form::add);
        }
        try{
            String body=http.exchange(java.net.URI.create(url.replace("[","%5B").replace("]","%5D")),HttpMethod.valueOf(method),new HttpEntity<>(form,headers),String.class).getBody();
            return json.readValue(body,new TypeReference<Map<String,Object>>(){});
        }catch(HttpStatusCodeException e){
            Map<String,Object> detail=Collections.emptyMap();
            try{Object value=json.readValue(e.getResponseBodyAsString(),Map.class).get("error");if(value instanceof Map)detail=(Map<String,Object>)value;}catch(Exception ignored){}
            String code=StripeFailureReasons.token(detail.get("code"));
            if(code.isEmpty())code=e.getRawStatusCode()==429?"rate_limit":e.getRawStatusCode()==401?"api_key_invalid":e.getRawStatusCode()==403?"permission_missing":"stripe_http_"+e.getRawStatusCode();
            StripeFailureException failure=new StripeFailureException("Stripe request failed (HTTP "+e.getRawStatusCode()+"). Please retry or contact support.",code,StripeFailureReasons.token(detail.get("decline_code")),StripeFailureReasons.token(detail.get("type")),StripeFailureReasons.message(detail.get("message")),StripeFailureReasons.token(e.getResponseHeaders()==null?null:e.getResponseHeaders().getFirst("Request-Id")),e.getRawStatusCode());
            recordFailure(method,path,values,failure);throw failure;
        }catch(Exception e){
            StripeFailureException failure=new StripeFailureException("Stripe is temporarily unavailable. Please try again.",e instanceof ResourceAccessException?"api_connection_error":"stripe_response_error","","api_error","Stripe connection or response could not be processed.","",0);
            recordFailure(method,path,values,failure);throw failure;
        }
    }
    private void recordFailure(String method,String path,Map<String,String> values,StripeFailureException failure){
        try{if(paymentFailures!=null)paymentFailures.apiFailure(method,path,values,failure);}catch(RuntimeException ignored){org.slf4j.LoggerFactory.getLogger(StripeClientImpl.class).warn("Stripe failure diagnostic could not be persisted; original error retained.");}
    }
}
