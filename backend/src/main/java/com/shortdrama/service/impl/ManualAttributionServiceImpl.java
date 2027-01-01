package com.shortdrama.service.impl;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.ManualAttributionService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.TrafficValues;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Service
public class ManualAttributionServiceImpl implements ManualAttributionService {
    // A manual owner is a reporting fallback. Real order links always win.
    static final String ORDER_JOINS=" LEFT JOIN nova_ad_order a ON a.order_id=o.id"+
        " LEFT JOIN nova_ad_visit v ON v.id=a.visit_id"+
        " LEFT JOIN nova_manual_attribution ma ON ma.subject=o.subject AND a.order_id IS NULL"+
        " LEFT JOIN nova_ad_link l ON l.id=COALESCE(v.link_id,ma.link_id)";
    static String unassigned(RevenueAccess revenue) {
        return " AND NOT EXISTS (SELECT 1 FROM nova_manual_attribution m WHERE m.subject=u.subject)"+
            " AND NOT EXISTS (SELECT 1 FROM nova_ad_user au WHERE au.subject=u.subject)"+
            " AND NOT EXISTS (SELECT 1 FROM nova_marketing_cohort c WHERE c.subject=u.subject)"+
            " AND NOT EXISTS (SELECT 1 FROM nova_payment_order po JOIN nova_ad_order ao ON ao.order_id=po.id"+
            " WHERE po.subject=u.subject AND "+revenue.orderCondition("po")+")";
    }
    static String paid(RevenueAccess revenue) {
        return " AND EXISTS (SELECT 1 FROM nova_payment_order po WHERE po.subject=u.subject AND po.status='PAID'"+
            " AND po.mode NOT IN ('mock','stripe_test') AND po.price_minor>0 AND "+revenue.orderCondition("po")+")";
    }
    private static final String ASSIGNABLE=unassigned(RevenueAccess.ADMIN)+paid(RevenueAccess.ADMIN);
    private final JdbcTemplate jdbc;
    private final String admin;
    public ManualAttributionServiceImpl(JdbcTemplate jdbc,@Value("${app.admin-username:admin}") String admin){
        this.jdbc=jdbc;this.admin=admin;
    }
    private static ResponseStatusException conflict(String text){return new ResponseStatusException(HttpStatus.CONFLICT,text);}
    private static final String OPTIONS=" FROM nova_ad_link l JOIN nova_ad_operator op ON op.id=l.operator_id"+
        " WHERE op.enabled=TRUE AND l.deleted=FALSE AND l.platform<>'manual'";
    public Map<String,Object> preview(String subject){
        List<Map<String,Object>> list=jdbc.queryForList("SELECT u.email,u.account_kind,u.subject FROM nova_user u WHERE u.subject=?"+ASSIGNABLE,subject);
        if(list.isEmpty())throw conflict("该用户已有来源或没有实际付费，请刷新列表");
        Map<String,Object> result=list.get(0);
        result.put("site",SiteWorkspaceContext.current());
        result.put("orders",jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,subject));
        result.put("paid",jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND status='PAID'",Integer.class,subject));
        result.put("options",jdbc.queryForList("SELECT DISTINCT op.id,op.name,l.drama_id"+OPTIONS+" ORDER BY op.name,l.drama_id"));
        result.put("firstDrama",jdbc.queryForList("SELECT drama_id FROM nova_watch_session WHERE subject=? ORDER BY started_at LIMIT 1",Integer.class,subject));
        return result;
    }
    @Transactional
    public Map<String,Object> assign(String subject,long operatorId,int dramaId,int expectedOrders,String reason,String site){
        if(!SiteWorkspaceContext.current().equals(site)||operatorId<=0||dramaId<=0||expectedOrders<=0||reason==null||reason.trim().isEmpty()||reason.length()>255)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请确认站点、投手、剧目、订单数和原因");
        List<String> accounts=jdbc.queryForList("SELECT account_kind FROM nova_user WHERE subject=? FOR UPDATE",String.class,subject);
        if(accounts.isEmpty()||"GUEST".equals(accounts.get(0)))throw conflict("仅支持已注册的会员，游客需先完成注册");
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT id,status FROM nova_payment_order WHERE subject=? ORDER BY id FOR UPDATE",subject);
        if(orders.size()!=expectedOrders)throw conflict("订单数有变化，请重新确认");
        if(jdbc.queryForList("SELECT u.subject FROM nova_user u WHERE u.subject=?"+ASSIGNABLE+" FOR UPDATE",subject).isEmpty())
            throw conflict("该用户已有归属或没有实际付费，未覆盖原记录");
        List<Map<String,Object>> links=jdbc.queryForList("SELECT op.name,l.product_id"+OPTIONS+" AND op.id=? AND l.drama_id=? FOR UPDATE",operatorId,dramaId);
        if(links.isEmpty())throw conflict("投手不可用或没有该剧的推广链接");
        Set<Object> products=new HashSet<>();
        for(Map<String,Object> link:links)products.add(link.get("product_id"));
        // This disabled reporting category is never a landing page and has no tracking pixel.
        String key="manual_"+operatorId+"_"+dramaId;
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_id,operator_name,product_id,drama_id,enabled,deleted,created_at)"+
            " VALUES(?,?,'manual','',?,?,?,?,FALSE,TRUE,UTC_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE id=id",
            key,"人工归属 · "+dramaId,operatorId,links.get(0).get("name"),products.size()==1?products.iterator().next():0,dramaId);
        Long linkId=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE traffic_id=? AND platform='manual' AND deleted=TRUE AND enabled=FALSE AND operator_id=? AND drama_id=? AND pixel_id IS NULL",Long.class,key,operatorId,dramaId);
        int paid=0;List<String> ids=new ArrayList<>();
        for(Map<String,Object> order:orders){
            ids.add(order.get("id").toString());
            if("PAID".equals(order.get("status")))paid++;
        }
        String assignment=TrafficValues.uuid();
        jdbc.update("INSERT INTO nova_manual_attribution(subject,assignment_id,link_id,operator_id,drama_id,reason,assigned_by,assigned_at,order_count,paid_count,order_ids)"+
            " VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(3),?,?,?)",subject,assignment,linkId,operatorId,dramaId,reason.trim(),admin,ids.size(),paid,String.join(",",ids));
        if(jdbc.update("INSERT INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at)"+
            " SELECT u.subject,?,'',?,"+AdminTime.sqlDay(RegistrationSql.CAPTURE_UTC)+",?,UTC_TIMESTAMP(3) FROM nova_user u WHERE u.subject=?",operatorId,dramaId,assignment,subject)!=1)
            throw conflict("获客归属写入失败");
        return jdbc.queryForMap("SELECT m.operator_id,op.name,m.drama_id,m.order_count,m.paid_count,m.assigned_at FROM nova_manual_attribution m JOIN nova_ad_operator op ON op.id=m.operator_id WHERE m.subject=?",subject);
    }
    // Persist a validated landing before signup. A visitor token, an IP, or a drama alone is insufficient.
    public void rememberVisit(String subject,String visit){
        if(subject==null||visit==null)return;
        jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) SELECT ?,v.id,v.id FROM nova_ad_visit v"+
            " JOIN nova_ad_visitor visitor ON visitor.id=v.visitor_id AND visitor.consent=TRUE WHERE v.id=?"+
            " ON DUPLICATE KEY UPDATE last_visit=VALUES(last_visit)",subject,visit);
    }
}
