package com.shortdrama.service.impl;
import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.*;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
@Service
public class StripePaymentProvider implements PaymentProvider {
    private final StripeProperties config;private final StripeBillingService stripe;
    public StripePaymentProvider(StripeProperties config,StripeBillingService stripe){this.config=config;this.stripe=stripe;}
    @Override public String mode(){return config.mode();}
    @Override public boolean available(){return stripe.available();}
    @Override public Map<String,Object> checkout(Map<String,Object> order){return stripe.checkout(order);}
    @Override public Receipt capture(Map<String,Object> order){throw new ResponseStatusException(HttpStatus.CONFLICT,"Stripe payments require server verification.");}
}
