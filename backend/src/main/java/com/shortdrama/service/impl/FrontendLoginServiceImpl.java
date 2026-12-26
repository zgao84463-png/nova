package com.shortdrama.service.impl;

import com.shortdrama.service.FrontendLoginService;
import com.shortdrama.utils.FrontendOrigins;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Short-lived, one-use PKCE handoff. Google tokens and identity stay on the backend. */
@Service
public class FrontendLoginServiceImpl implements FrontendLoginService {
    private static final long TTL=120000;
    private final Map<String,Ticket> tickets=new HashMap<>();
    private final SecureRandom random=new SecureRandom();
    private final String frontend;
    private Clock clock=Clock.systemUTC();
    public FrontendLoginServiceImpl(@Value("${app.frontend-url}") String frontend){this.frontend=frontend;}
    private static final class Ticket {
        final String origin,challenge;final Authentication authentication;final long until;
        Ticket(String o,String c,Authentication a,long u){origin=o;challenge=c;authentication=a;until=u;}
    }
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Login has expired. Please sign in again.");}
    public static String digest(String value){try{return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    @Override public synchronized String issue(String origin,String challenge,Authentication authentication){
        if(!FrontendOrigins.allowed(origin,frontend)||challenge==null||!challenge.matches("[A-Za-z0-9_-]{43}")||authentication==null||!authentication.isAuthenticated()||!(authentication.getPrincipal() instanceof OidcUser))throw invalid();
        long now=clock.millis();tickets.values().removeIf(t->t.until<=now);
        if(tickets.size()>=4096)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Please try signing in again shortly.");
        byte[] bytes=new byte[32];random.nextBytes(bytes);String code=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tickets.put(digest(code),new Ticket(FrontendOrigins.normalize(origin),challenge,authentication,now+TTL));return code;
    }
    @Override public synchronized Authentication consume(String origin,String code,String verifier){
        if(code==null||!code.matches("[A-Za-z0-9_-]{43}")||verifier==null||!verifier.matches("[A-Za-z0-9_-]{43,128}"))throw invalid();
        String key=digest(code);Ticket ticket=tickets.get(key);
        if(ticket==null)throw invalid();
        if(ticket.until<=clock.millis()){tickets.remove(key);throw invalid();}
        if(!FrontendOrigins.allowed(origin,frontend)||!ticket.origin.equals(FrontendOrigins.normalize(origin))||!MessageDigest.isEqual(ticket.challenge.getBytes(StandardCharsets.US_ASCII),digest(verifier).getBytes(StandardCharsets.US_ASCII)))throw invalid();
        tickets.remove(key);return ticket.authentication;
    }
}
