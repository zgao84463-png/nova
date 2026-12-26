package com.shortdrama.service.impl;

import com.shortdrama.service.FirstConversionService;
import com.shortdrama.service.ConversionPayloadBuilder;
import com.shortdrama.service.SubmittedCardPayment;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.TrafficValues;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FirstConversionServiceImpl implements FirstConversionService {
    private final JdbcTemplate jdbc;
    public FirstConversionServiceImpl(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private String channel(String mode) { return "live".equals(mode)?"live":"test"; }

    /** 唯一键在数据库内串行领取；与调用方事件及业务事务一起提交或回滚。 */
    @Override @Transactional
    public String reserve(String subject,String name,String mode,String candidate) {
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE subject=VALUES(subject)",subject,name,channel(mode),candidate,TrafficValues.now());
        return jdbc.queryForObject("SELECT event_id FROM nova_ad_first_conversion WHERE subject=? AND event_name=? AND channel=?",String.class,subject,name,channel(mode));
    }

    /** 每个账户每天第一笔真实主动付款占用当日资格。 */
    @Override public String dailyPurchaseKey(Map<String,Object> order) {
        Object raw=order.get("paid_at");
        if(raw==null)return null;
        LocalDateTime paid=raw instanceof Timestamp?((Timestamp)raw).toLocalDateTime():(LocalDateTime)raw;
        LocalDate day=paid.toInstant(ZoneOffset.UTC).atOffset(AdminTime.OFFSET).toLocalDate();
        String subject=order.get("subject").toString();
        List<String> first=jdbc.queryForList(
            "SELECT o.id FROM nova_payment_order o WHERE o.subject=? AND o.status='PAID' "
                + "AND o.mode NOT IN ('mock','stripe_test') AND o.price_minor>0 "
                + "AND o.paid_at>=? AND o.paid_at<? AND "+SubmittedCardPayment.activePurchase("o")
                + " ORDER BY o.paid_at,o.id LIMIT 1",
            String.class,subject,AdminTime.utcStart(day),AdminTime.utcStart(day.plusDays(1)));
        return first.contains(order.get("id"))?FACEBOOK_PURCHASE_PREFIX+day+":"+ConversionPayloadBuilder.hash(subject):null;
    }

    // Existing guest events retain their original identifiers after login. Resolve by
    // the merged subject and the original checkout day/link, including prior sends.
    @Override public String checkoutEvent(String subject,String mode,long link,String day) {
        List<String> events=jdbc.queryForList(
            "SELECT e.id FROM nova_ad_event e WHERE e.subject=? AND e.event_name='InitiateCheckout'"+
            " AND e.mode=? AND e.link_id=? AND e.dedupe_key LIKE ?"+
            " ORDER BY EXISTS(SELECT 1 FROM nova_ad_delivery d WHERE d.event_id=e.id AND d.status='SENT') DESC,"+
            " e.created_at,e.id LIMIT 1",String.class,subject,mode,link,"checkout2:"+mode+":"+day+":"+link+":%");
        return events.isEmpty()?null:events.get(0);
    }

    /** Legacy event keys still use the original delivery gate. */
    @Override public boolean allows(Map<String,Object> event) {
        String key=Objects.toString(event.get("dedupe_key"),"");
        String name=Objects.toString(event.get("event_name"),"");
        if("PageView".equals(name))return key.equals("page2:"+event.get("visit_id"));
        if("ViewContent".equals(name))return key.startsWith("view2:") && key.endsWith(":"+event.get("content_id"));
        if("InitiateCheckout".equals(name) && key.startsWith("checkout2:")){
            String[] parts=key.split(":");
            if(parts.length!=5 || !event.get("id").equals(checkoutEvent(event.get("subject").toString(),
                event.get("mode").toString(),((Number)event.get("link_id")).longValue(),parts[2])))return false;
            return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM nova_ad_order a JOIN nova_ad_visit v ON v.id=a.visit_id "+
                "JOIN nova_payment_order o ON o.id=a.order_id WHERE a.order_id=? AND a.visit_id=? AND v.link_id=? "+
                "AND o.subject=? AND "+SubmittedCardPayment.activePurchase("o")+")",Boolean.class,event.get("order_id"),event.get("visit_id"),
                event.get("link_id"),event.get("subject")));
        }
        if("Purchase".equals(event.get("event_name")) && key.startsWith(FACEBOOK_PURCHASE_PREFIX)){
            if(!"live".equals(event.get("mode")))return false;
            // The immutable event key can contain a former guest subject hash. Prove ownership
            // through the persisted event and order, then re-evaluate the merged account's day.
            List<Map<String,Object>> orders=jdbc.queryForList(
                "SELECT o.id,o.subject,o.paid_at FROM nova_payment_order o JOIN nova_ad_order a ON a.order_id=o.id "+
                "JOIN nova_ad_visit v ON v.id=a.visit_id JOIN nova_ad_event e ON e.order_id=o.id AND e.visit_id=v.id "+
                "WHERE o.id=? AND v.id=? AND v.link_id=? AND e.link_id=v.link_id AND e.id=? AND e.dedupe_key=? "+
                "AND e.subject=o.subject AND o.subject=? AND e.mode='live' AND e.event_name='Purchase'",
                event.get("order_id"),event.get("visit_id"),event.get("link_id"),event.get("id"),key,event.get("subject"));
            if(orders.isEmpty())return false;
            String expected=dailyPurchaseKey(orders.get(0));
            if(expected==null)return false;
            String prefix=expected.substring(0,expected.lastIndexOf(':')+1);
            if(!key.startsWith(prefix)||key.length()!=expected.length())return false;
            return !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM nova_ad_event other JOIN nova_ad_delivery d ON d.event_id=other.id "+
                "WHERE other.subject=? AND other.event_name='Purchase' AND other.mode='live' AND other.id<>? "+
                "AND other.dedupe_key LIKE ? AND d.status='SENT')",Boolean.class,event.get("subject"),event.get("id"),prefix+"%"));
        }
        return jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_first_conversion f "
            + "WHERE f.subject=? AND f.event_name=? AND f.channel=? AND f.event_id=? "
            + "AND NOT EXISTS (SELECT 1 FROM nova_ad_event e JOIN nova_ad_delivery d ON d.event_id=e.id "
            + "WHERE e.subject=f.subject AND e.event_name=f.event_name AND IF(e.mode='live','live','test')=f.channel "
            + "AND e.id<>f.event_id AND d.status='SENT' AND e.dedupe_key NOT LIKE ?)",
            Integer.class,event.get("subject"),event.get("event_name"),channel(Objects.toString(event.get("mode"),"")),event.get("id"),FACEBOOK_PURCHASE_PREFIX+"%")==1;
    }

    /** 只执行一次，保留历史记录；重启不会把后来创建的账户误标为历史账户。 */
    @Override @Transactional public void initializeHistory() {
        jdbc.update("INSERT INTO nova_ad_first_migration(id,completed) VALUES (1,FALSE) ON DUPLICATE KEY UPDATE id=id");
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT completed FROM nova_ad_first_migration WHERE id=1 FOR UPDATE",Boolean.class)))return;
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT e.subject,e.event_name,IF(e.mode='live','live','test'),e.id,e.created_at FROM nova_ad_event e WHERE e.subject<>'' AND e.event_name IN ('CompleteRegistration','InitiateCheckout','Purchase') AND NOT EXISTS (SELECT 1 FROM nova_ad_event earlier WHERE earlier.subject=e.subject AND earlier.event_name=e.event_name AND IF(earlier.mode='live','live','test')=IF(e.mode='live','live','test') AND (earlier.created_at<e.created_at OR (earlier.created_at=e.created_at AND earlier.id<e.id))) ON DUPLICATE KEY UPDATE subject=VALUES(subject)");
        // 后来的事件已经成功过，不能再重试更早的一条造成重复转化。
        jdbc.update("UPDATE nova_ad_first_conversion f SET f.event_id=NULL WHERE EXISTS (SELECT 1 FROM nova_ad_event e JOIN nova_ad_delivery d ON d.event_id=e.id WHERE e.subject=f.subject AND e.event_name=f.event_name AND IF(e.mode='live','live','test')=f.channel AND e.id<>f.event_id AND d.status='SENT')");
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT subject,'CompleteRegistration','live',NULL,UTC_TIMESTAMP(3) FROM nova_user WHERE account_kind<>'GUEST' ON DUPLICATE KEY UPDATE subject=VALUES(subject)");
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT subject,'CompleteRegistration','live',NULL,MIN(created_at) FROM nova_account_activity WHERE event_name IN ('REGISTER','LOGIN') GROUP BY subject ON DUPLICATE KEY UPDATE subject=VALUES(subject)");
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT subject,'Purchase',IF(mode IN ('mock','stripe_test'),'test','live'),NULL,MIN(COALESCE(paid_at,created_at)) FROM nova_payment_order WHERE status='PAID' GROUP BY subject,IF(mode IN ('mock','stripe_test'),'test','live') ON DUPLICATE KEY UPDATE subject=VALUES(subject)");
        jdbc.update("UPDATE nova_ad_first_migration SET completed=TRUE WHERE id=1");
    }
}
