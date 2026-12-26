package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;

import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;

/** 统一识别游客、邮箱和 Google 账户；身份只能来自认证会话或服务端签发的随机 Cookie。 */
@Service("accountIdentityService")
public class AccountIdentityServiceImpl implements AccountIdentityService {
    
    private final JdbcTemplate jdbc;
    private final LibraryService library;
    private final MarketingAnalyticsService marketing;
    private final boolean secureCookie;
    private final SecureRandom random=new SecureRandom();
    public AccountIdentityServiceImpl(JdbcTemplate jdbc,LibraryService library,@Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie,MarketingAnalyticsService marketing) {
        this.jdbc=jdbc;this.library=library;this.secureCookie=secureCookie;this.marketing=marketing;
    }
    private ServletRequestAttributes attributes(){return (ServletRequestAttributes)RequestContextHolder.currentRequestAttributes();}
    private HttpServletRequest request(){return attributes().getRequest();}
    @Override
    public boolean authenticated(){Authentication a=SecurityContextHolder.getContext().getAuthentication();return a!=null&&a.isAuthenticated()&&(a.getPrincipal() instanceof OidcUser||a.getPrincipal() instanceof EmailPrincipal);}
    /** 控制器事务持有游客身份行锁，购买与权益合并串行执行，避免迁移期间漏单或重复入账。 */
    @Override
    @Transactional public String subject() {
        Object cached=request().getAttribute("NOVA_ACCOUNT_SUBJECT");if(cached!=null)return cached.toString();
        String subject;
        if(authenticated()) {
            Object p=SecurityContextHolder.getContext().getAuthentication().getPrincipal();
            if(p instanceof OidcUser){library.user((OidcUser)p);subject=((OidcUser)p).getSubject();}
            else subject=((EmailPrincipal)p).getSubject();
            check(subject);claimGuest(subject);
        } else subject=guest();
        request().setAttribute("NOVA_ACCOUNT_SUBJECT",subject);return subject;
    }
    /** 邮箱认证会话只保存本站 subject，不保存原始密码和邮箱凭据。 */
    
    @Override
    public void check(String subject){List<String> statuses=jdbc.queryForList("SELECT status FROM nova_user WHERE subject=?",String.class,subject);if(statuses.isEmpty()||!"ACTIVE".equals(statuses.get(0)))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"This account is unavailable.");}
    @Override
    public Map<String,Object> profile(String subject){return jdbc.queryForMap("SELECT display_name AS name,email,avatar,account_kind AS accountKind FROM nova_user WHERE subject=?",subject);}
    @Override
    public boolean checkoutGuest(String subject) {
        return BillingSites.guestEntitlementsEnabled() && jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM nova_account_activity WHERE subject=? AND event_name='REGISTER' AND content_id=?)",
            Integer.class,subject,GUEST_CHECKOUT_REGISTRATION)==1;
    }
    @Override
    @Transactional public String purchaseSubject() {
        // 邮箱注册会保留 guest: 编号，购买权限只看当前认证会话。
        if (!BillingSites.guestCheckoutEnabled() && !authenticated())
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in to purchase.");
        return checkoutSubject();
    }
    @Override
    @Transactional public String checkoutSubject() {
        if (authenticated()) return subject();
        if (BillingSites.guestEntitlementsEnabled()) {
            Map<String,Object> row=guestRow();
            if (row!=null) {
                String subject=row.get("subject").toString();
                check(subject);
                if (checkoutGuest(subject)) return subject;
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in to purchase and unlock paid episodes.");
    }
    @Override @Transactional public String existingSubject() {
        if(authenticated()) return subject();
        Map<String,Object> row=guestRow();
        return row==null?null:row.get("subject").toString();
    }
    private String token(){HttpServletRequest req=request();if(req.getCookies()!=null)for(Cookie c:req.getCookies())if(COOKIE.equals(c.getName())&&c.getValue().matches("[a-f0-9]{64}"))return c.getValue();HttpSession s=req.getSession(false);return s==null?null:(String)s.getAttribute(COOKIE);}
    private Map<String,Object> guestRow(){String token=token();if(token==null)return null;List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_guest_identity WHERE token_hash=? AND claimed=FALSE AND expires_at>? FOR UPDATE",ConversionPayloadBuilder.hash(token),now());return rows.isEmpty()?null:rows.get(0);}
    private void cookie(String token,int age){attributes().getResponse().addHeader("Set-Cookie",COOKIE+"="+token+"; Path=/; Max-Age="+age+"; HttpOnly; SameSite=Lax"+(secureCookie||request().isSecure()?"; Secure":""));}
    /** Cookie 有效期一年；数据库仅存 Token 哈希。伪造、过期和已认领 Token 均无法读取原钱包。 */
    private String guest(){Map<String,Object> row=guestRow();if(row!=null){String s=row.get("subject").toString();check(s);return s;}
        byte[] bytes=new byte[32];random.nextBytes(bytes);StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format("%02x",v&255));String token=b.toString(),subject="guest:"+UUID.randomUUID().toString();
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,status,account_kind) VALUES (?,'Guest','','','ACTIVE','GUEST')",subject);
        jdbc.update("INSERT INTO nova_guest_identity(token_hash,subject,expires_at) VALUES (?,?,?)",ConversionPayloadBuilder.hash(token),subject,now().plusDays(365));
        request().getSession().setAttribute(COOKIE,token);cookie(token,31536000);return subject;
    }
    /** 在已验证登录后迁移游客权益；锁定身份和双方钱包，重复认领不会重复加币或延长时长。 */
    @Override
    @Transactional public void claimGuest(String target) {
        Map<String,Object> row=guestRow();if(row==null)return;
        String source=row.get("subject").toString();check(source);
        if(!source.equals(target)) merge(source,target);
        jdbc.update("UPDATE nova_guest_identity SET claimed=TRUE WHERE token_hash=?",row.get("token_hash"));
        request().getSession().removeAttribute(COOKIE);cookie("",0);
    }
    private void merge(String source,String target) {
        // 钱包按稳定顺序加锁。已登录请求只锁自己的钱包，不会形成反向等待。
        List<String> subjects=new ArrayList<>(Arrays.asList(source,target));Collections.sort(subjects);
        for(String s:subjects){jdbc.update("INSERT INTO nova_wallet(subject) VALUES (?) ON DUPLICATE KEY UPDATE subject=subject",s);jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=? FOR UPDATE",s);}
        Map<String,Object> guest=jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=?",source),member=jdbc.queryForMap("SELECT * FROM nova_wallet WHERE subject=?",target);
        LocalDateTime guestUntil=date(guest.get("subscription_until")),memberUntil=date(member.get("subscription_until")),now=now();
        if(guestUntil!=null&&guestUntil.isAfter(now)){LocalDateTime start=memberUntil!=null&&memberUntil.isAfter(now)?memberUntil:now;memberUntil=start.plusNanos(Duration.between(now,guestUntil).toNanos());}
        jdbc.update("UPDATE nova_wallet SET coins=coins+?,subscription_until=? WHERE subject=?",guest.get("coins"),memberUntil,target);
        jdbc.update("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) SELECT ?,drama_id,episode_number,coins_spent,created_at FROM nova_episode_unlock WHERE subject=? ON DUPLICATE KEY UPDATE subject=VALUES(subject)",target,source);
        jdbc.update("INSERT INTO nova_favorite(subject,drama_id) SELECT ?,drama_id FROM nova_favorite WHERE subject=? ON DUPLICATE KEY UPDATE subject=VALUES(subject)",target,source);
        jdbc.update("INSERT INTO nova_like(subject,drama_id) SELECT ?,drama_id FROM nova_like WHERE subject=? ON DUPLICATE KEY UPDATE subject=VALUES(subject)",target,source);
        // 相同短剧保留最新观看进度。
        jdbc.update("INSERT INTO nova_progress(subject,drama_id,episode_number,seconds,updated_at) SELECT ?,src.drama_id,src.episode_number,src.seconds,src.updated_at FROM nova_progress src WHERE src.subject=? ON DUPLICATE KEY UPDATE episode_number=IF(VALUES(updated_at)>nova_progress.updated_at,VALUES(episode_number),nova_progress.episode_number),seconds=IF(VALUES(updated_at)>nova_progress.updated_at,VALUES(seconds),nova_progress.seconds),updated_at=GREATEST(nova_progress.updated_at,VALUES(updated_at))",target,source);
        jdbc.update("UPDATE nova_payment_order g JOIN nova_payment_order m ON m.subject=? AND m.request_key=g.request_key SET g.request_key=SHA2(CONCAT(g.id,g.request_key),256) WHERE g.subject=?",target,source);
        // Keep the local subscription and its original order together. Only move matching
        // guest-owned records in this verified claim. Provider identifiers stay unchanged.
        jdbc.update("UPDATE nova_stripe_subscription s JOIN nova_payment_order o ON o.id=s.order_id "+
            "SET s.subject=? WHERE s.subject=? AND o.subject=? AND "+
            "((o.mode='stripe' AND s.environment='live') OR (o.mode='stripe_test' AND s.environment='test'))",
            target,source,source);
        jdbc.update("UPDATE nova_payment_order SET subject=? WHERE subject=?",target,source);
        jdbc.update("UPDATE nova_coin_ledger SET reference_id=CONCAT('merged:',SHA2(CONCAT(?,kind,reference_id),256)) WHERE subject=? AND kind='UNLOCK'",source,source);
        jdbc.update("UPDATE nova_coin_ledger SET subject=? WHERE subject=?",target,source);
        long balance=0;for(Map<String,Object> entry:jdbc.queryForList("SELECT id,delta FROM nova_coin_ledger WHERE subject=? ORDER BY created_at,id FOR UPDATE",target)){balance+=((Number)entry.get("delta")).longValue();jdbc.update("UPDATE nova_coin_ledger SET balance_after=? WHERE id=?",balance,entry.get("id"));}
        jdbc.update("UPDATE nova_account_activity SET subject=? WHERE subject=?",target,source);
        jdbc.update("UPDATE nova_watch_session SET subject=? WHERE subject=?",target,source);
        // 游客展示快照随账户合并；请求键冲突只调整旧键，保留事件编号及既有回传去重。
        jdbc.update("UPDATE nova_paywall_view g JOIN nova_paywall_view m ON m.subject=? AND m.request_key=g.request_key SET g.request_key=SHA2(CONCAT(g.id,g.request_key),256) WHERE g.subject=?",target,source);
        jdbc.update("UPDATE nova_paywall_view SET subject=? WHERE subject=?",target,source);
        jdbc.update("UPDATE nova_ad_event SET subject=? WHERE subject=?",target,source);
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT ?,s.event_name,s.channel,s.event_id,s.occurred_at FROM nova_ad_first_conversion s WHERE s.subject=? AND s.event_name<>'CompleteRegistration' ON DUPLICATE KEY UPDATE event_id=IF(VALUES(occurred_at)<nova_ad_first_conversion.occurred_at,VALUES(event_id),nova_ad_first_conversion.event_id),occurred_at=LEAST(nova_ad_first_conversion.occurred_at,VALUES(occurred_at))",target,source);
        jdbc.update("DELETE FROM nova_ad_first_conversion WHERE subject=?",source);
        jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) SELECT ?,first_visit,last_visit FROM nova_ad_user WHERE subject=? ON DUPLICATE KEY UPDATE subject=VALUES(subject)",target,source);
        jdbc.update("DELETE FROM nova_ad_user WHERE subject=?",source);
        marketing.mergeSubject(source,target);
        for(String table:Arrays.asList("nova_episode_unlock","nova_favorite","nova_like","nova_progress","nova_wallet"))jdbc.update("DELETE FROM "+table+" WHERE subject=?",source);
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject=?",source);
    }
    @Override
    public void activity(String subject,String event,String content){if(com.shortdrama.utils.MetaBotTraffic.currentRequestExcluded())return;jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,?,?,?)",subject,event,content,now());}
    private LocalDateTime now(){return LocalDateTime.now(ZoneOffset.UTC);}
    private LocalDateTime date(Object value){return value==null?null:value instanceof LocalDateTime?(LocalDateTime)value:((java.sql.Timestamp)value).toLocalDateTime();}
}
