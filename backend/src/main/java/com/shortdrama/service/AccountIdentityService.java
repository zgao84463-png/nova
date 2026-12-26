package com.shortdrama.service;

import java.time.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.web.context.request.*;

/** AccountIdentityService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AccountIdentityService {
    boolean authenticated();

    String subject();
    String existingSubject();
    /** 读取历史记录和使用已购权益。 */
    String checkoutSubject();
    /** 仅用于发起新购买或主动支付。 */
    String purchaseSubject();
    boolean checkoutGuest(String subject);

    void check(String subject);

    Map<String, Object> profile(String subject);

    void claimGuest(String target);

    void activity(String subject, String event, String content);

    public static final String COOKIE="NOVA_GUEST";
    String GUEST_CHECKOUT_REGISTRATION = "guest_checkout";

    public static class EmailPrincipal implements java.io.Serializable {
        private static final long serialVersionUID=1L;
        private final String subject;
        public EmailPrincipal(String subject){this.subject=subject;}
        public String getSubject(){return subject;}
        @Override public String toString(){return subject;}
    }
}
