package com.shortdrama.config;

import javax.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Non-inheritable, request-bound scope. A stale flag alone can never route a worker to demo. */
public final class DemoDataSourceContext {
    private static final ThreadLocal<HttpServletRequest> REQUEST = new ThreadLocal<>();
    private DemoDataSourceContext(){}
    static void enter(HttpServletRequest request){request.setAttribute(DemoDataSourceContext.class.getName(),request);REQUEST.set(request);}
    public static void clear(){REQUEST.remove();}
    /** Demo payments must pass REAL filters even when the local Stripe configuration is test mode. */
    public static String paymentEnvironment(String normal){return isDemo()?"live":normal;}
    public static boolean isDemo(){
        Object attributes=RequestContextHolder.getRequestAttributes();
        return REQUEST.get()!=null && attributes instanceof ServletRequestAttributes
            && ((ServletRequestAttributes)attributes).getRequest().getAttribute(DemoDataSourceContext.class.getName())==REQUEST.get();
    }
}
