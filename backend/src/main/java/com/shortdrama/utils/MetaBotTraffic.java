package com.shortdrama.utils;

import java.util.Locale;
import javax.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Meta（Facebook）机器人流量分类。只看 User-Agent 与容器给出的 remoteAddr（生产 Tomcat 已按可信 Cloudflare 代理转换为真实客户端 IP），
 * 不读取请求自报的 CF-Connecting-IP / X-Forwarded-For。
 * <ul>
 * <li>FB / Instagram 内置浏览器（FBAN、FBAV、FB_IAB、Instagram）一律视为真人，优先于其他规则，绝不拦截、照常统计。</li>
 * <li>meta-externalagent（Meta AI 抓取）直接 403。</li>
 * <li>自称 facebookexternalhit / facebookcatalog / meta-externalfetcher 等 Meta 爬虫：来源 IP 在 Meta（AS32934）网段内为真爬虫，
 * 页面照常返回但不计入统计、不产生像素/CAPI 回传；不在网段内为假冒，403。网段表不可用时不拦截，只排除统计。</li>
 * </ul>
 */
public final class MetaBotTraffic {
    public enum Kind { NORMAL, IN_APP_BROWSER, AI_AGENT, CRAWLER_VERIFIED, CRAWLER_UNVERIFIED, CRAWLER_FAKE }

    public static final String ATTRIBUTE = "nova.metaBotTraffic";
    private static final String[] IN_APP = {"fban", "fbav", "fb_iab", "instagram"};
    private static final String[] AI_AGENTS = {"meta-externalagent"};
    private static final String[] CRAWLERS = {"facebookexternalhit", "facebookcatalog", "meta-externalfetcher", "meta-externalads", "facebookbot", "facebot"};

    private MetaBotTraffic() {}

    /** 仅凭 User-Agent 的初步分类：真人内置浏览器 / AI 抓取 / 自称 Meta 爬虫 / 普通。 */
    static Kind userAgentKind(String userAgent) {
        if (userAgent == null || userAgent.isEmpty()) return Kind.NORMAL;
        String ua = userAgent.toLowerCase(Locale.ROOT);
        if (containsAny(ua, IN_APP)) return Kind.IN_APP_BROWSER;
        if (containsAny(ua, AI_AGENTS)) return Kind.AI_AGENT;
        if (containsAny(ua, CRAWLERS)) return Kind.CRAWLER_UNVERIFIED;
        return Kind.NORMAL;
    }

    /** 完整分类。networks 为 null 或为空表示网段表不可用：自称爬虫不拦截，只排除统计。 */
    public static Kind classify(String userAgent, String remoteAddr, MetaNetworks networks) {
        Kind kind = userAgentKind(userAgent);
        if (kind != Kind.CRAWLER_UNVERIFIED) return kind;
        if (networks == null || networks.isEmpty()) return Kind.CRAWLER_UNVERIFIED;
        return networks.contains(remoteAddr) ? Kind.CRAWLER_VERIFIED : Kind.CRAWLER_FAKE;
    }

    /** 需要直接返回 403 的类别。 */
    public static boolean blocked(Kind kind) { return kind == Kind.AI_AGENT || kind == Kind.CRAWLER_FAKE; }

    /** 不计入访问、播放、注册、订单归因等统计，也不产生像素/CAPI 回传的类别。 */
    public static boolean excludedFromMeasurement(Kind kind) {
        return kind == Kind.AI_AGENT || kind == Kind.CRAWLER_VERIFIED || kind == Kind.CRAWLER_UNVERIFIED || kind == Kind.CRAWLER_FAKE;
    }

    /** 过滤器写入的分类；没有经过过滤器的请求（例如单元测试直接调用）按 UA 兜底判断。 */
    public static boolean excluded(HttpServletRequest request) {
        if (request == null) return false;
        Object kind = request.getAttribute(ATTRIBUTE);
        if (kind instanceof Kind) return excludedFromMeasurement((Kind) kind);
        return excludedFromMeasurement(userAgentKind(request.getHeader("User-Agent")));
    }

    /** 当前线程请求（定时任务、Webhook 外部线程等无请求上下文时返回 false）。 */
    public static boolean currentRequestExcluded() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes && excluded(((ServletRequestAttributes) attrs).getRequest());
    }

    /** 回传前兜底：已保存的访问 UA 属于 Meta 爬虫或 AI 抓取（且不是内置浏览器）则不回传。 */
    public static boolean crawlerUserAgent(String userAgent) {
        Kind kind = userAgentKind(userAgent);
        return kind == Kind.AI_AGENT || kind == Kind.CRAWLER_UNVERIFIED;
    }

    private static boolean containsAny(String value, String[] tokens) {
        for (String token : tokens) if (value.contains(token)) return true;
        return false;
    }
}
