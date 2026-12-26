package com.shortdrama.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Contains only whitelisted, sanitized diagnostics; no raw Stripe response. */
public class StripeFailureException extends ResponseStatusException {
    public final String code,declineCode,errorType,providerMessage,requestId;
    public final int providerStatus;
    public StripeFailureException(String publicMessage,String code,String decline,String type,String message,String requestId,int status){
        super(HttpStatus.BAD_GATEWAY,publicMessage);
        this.code=code;this.declineCode=decline;this.errorType=type;this.providerMessage=message;this.requestId=requestId;this.providerStatus=status;
    }
}
