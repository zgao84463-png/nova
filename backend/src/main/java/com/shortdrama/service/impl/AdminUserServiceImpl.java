package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.AdminCatalogValidation;

import com.shortdrama.service.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 用户管理：分页查询、资料修改、启用/禁用以及删除账户关联数据。 */
@Service("adminUserService")
public class AdminUserServiceImpl implements AdminUserService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private final JdbcTemplate jdbc;
    public AdminUserServiceImpl(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Map<String,Object> list(String query,String status,int page,int size) {
        Pagination.validate(page,size);
        if (page < 1 || page > 100000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "页码无效");
        String q = AdminCatalogValidation.text(query, 255, "搜索词", false);
        String filter = AdminCatalogValidation.text(status, 20, "状态", false);
        if (!filter.isEmpty()) checkStatus(filter);
        String where = " WHERE 1 = 1";
        List<Object> args = new ArrayList<>();
        if (!q.isEmpty()) {
            // subject 保持 ASCII 二进制主键；仅在搜索表达式转为 UTF-8，允许中文和 emoji 关键词。
            where += " AND (display_name LIKE ? OR email LIKE ? OR CONVERT(subject USING utf8mb4) COLLATE utf8mb4_bin LIKE ?)";
            String pattern = "%" + q + "%"; args.add(pattern); args.add(pattern); args.add(pattern);
        }
        if (!filter.isEmpty()) { where += " AND status = ?"; args.add(filter); }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM nova_user" + where, Long.class, args.toArray());
        page=Pagination.current(page,size,total);args.add(size); args.add((page - 1) * size);
        List<Map<String, Object>> items = jdbc.queryForList(
            "SELECT profile.subject,profile.display_name,profile.email,profile.avatar,profile.status,profile.account_kind,"+
            "keys_page.registered_at,profile.created_at FROM (SELECT u.subject,u.created_at,"+
            RegistrationSql.UTC+" AS registered_at"+RegistrationSql.USERS+where+RegistrationSql.USER_SORT+
            ") keys_page JOIN nova_user profile ON profile.subject=keys_page.subject "+
            "ORDER BY keys_page.registered_at DESC,keys_page.created_at DESC,keys_page.subject", args.toArray());
        AdminTime.utcRows(items,"registered_at");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items); data.put("total", total); data.put("page", page); data.put("pageSize", size);
        return data;
    }

    /** 每次只更新明确提交的字段，比较旧值后再写，避免跨页面撤销禁用。 */
    @Override
    @Transactional
    public void update(String subject,String displayName,String expectedDisplayName,String status,String expectedStatus) {
        if((displayName==null)==(status==null))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"请刷新页面，分别修改昵称和账号状态");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT display_name,status FROM nova_user WHERE subject=? FOR UPDATE",subject);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"用户不存在");
        Map<String,Object> before=rows.get(0);
        if(displayName!=null) {
            String name=AdminCatalogValidation.text(displayName,255,"显示名称",true);
            if(!Objects.toString(before.get("display_name"),"").equals(expectedDisplayName))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"昵称已被其他人修改，请重新读取后再保存");
            jdbc.update("UPDATE nova_user SET display_name=? WHERE subject=?",name,subject);
        } else {
            checkStatus(status);
            if(!status.equals(expectedStatus) && Objects.equals(expectedStatus,before.get("status")))
                jdbc.update("UPDATE nova_user SET status=? WHERE subject=?",status,subject);
            else throw new ResponseStatusException(HttpStatus.CONFLICT,"账号状态已变化，请刷新后再操作");
        }
    }

    /** 先清理用户收藏和观看进度，再删除用户；有效 Google 身份下次登录可重新注册。 */
    @Override
    @Transactional
    public void delete(String subject) {
        requireUser(subject);
        // 与发表评论共用用户行锁，删除完成后不能留下并发新建的孤立评论。
        jdbc.queryForList("SELECT subject FROM nova_user WHERE subject=? FOR UPDATE", subject);
        // 与充值和扣币使用同一钱包行锁，财务保护查询使用当前读，防止并发付款时误删账户余额。
        jdbc.queryForList("SELECT subject FROM nova_wallet WHERE subject=? FOR UPDATE",subject);
        if (!jdbc.queryForList("SELECT id FROM nova_payment_order WHERE subject=? LIMIT 1 FOR UPDATE",subject).isEmpty() ||
            !jdbc.queryForList("SELECT id FROM nova_coin_ledger WHERE subject=? LIMIT 1 FOR UPDATE",subject).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"用户有支付或金币记录，请禁用账户以保留财务记录");
        jdbc.update("DELETE FROM nova_episode_unlock WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_wallet WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_favorite WHERE subject = ?", subject);
        jdbc.update("DELETE FROM nova_like WHERE subject = ?", subject);
        if(com.shortdrama.config.SharedCatalogContext.enabled()) sharedCatalog.deleteActor(subject);
        jdbc.update("DELETE FROM nova_comment_like WHERE subject = ?", subject);
        jdbc.update("DELETE FROM nova_comment WHERE subject = ?", subject);
        jdbc.update("DELETE FROM nova_progress WHERE subject = ?", subject);
        // 没有财务记录的账户可删除；解除广告访客关联，历史汇总事件保留匿名记录。
        jdbc.update("DELETE FROM nova_ad_user WHERE subject=?",subject);
        jdbc.update("UPDATE nova_ad_event SET subject='' WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_account_activity WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_watch_session WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_paywall_view WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_guest_identity WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_user WHERE subject = ?", subject);
    }

    /** 限定受支持的账户状态，未知值返回 400。 */
    private void checkStatus(String status) {
        if (!"ACTIVE".equals(status) && !"DISABLED".equals(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "账户状态无效");
    }
    private void requireUser(String subject) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM nova_user WHERE subject = ?", Integer.class, subject);
        if (count == null || count == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户不存在");
    }
    /** 查看账户和游客已保存的行为；不返回密码哈希、身份 Cookie 或访问令牌。 */
    @Override
    public List<Map<String,Object>> activity(String subject,RevenueAccess revenue) {
        requireUser(subject);
        return AdminTime.utcRows(jdbc.queryForList(activitySelect()+activityWhere(revenue)+" ORDER BY a.id DESC LIMIT 100",subject),"created_at");
    }
    /** 查询完整用户行为记录；旧的最近 100 条接口仍兼容已有客户端。 */
    @Override
    public Map<String,Object> activityPage(String subject,int page,int size,RevenueAccess revenue) {
        requireUser(subject);Pagination.validate(page,size);
        String where=activityWhere(revenue);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity a"+where,Long.class,subject);
        page=Pagination.current(page,size,total);Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",size);
        out.put("items",AdminTime.utcRows(jdbc.queryForList(activitySelect()+where+" ORDER BY a.id DESC LIMIT ? OFFSET ?",subject,size,(page-1)*size),"created_at"));return out;
    }

    private String activityWhere(RevenueAccess revenue) {
        String where=" WHERE a.subject=?";
        if(revenue.allowsRenewals())return where;
        return where+" AND (a.event_name IN ('REGISTER','LOGIN','VIEW_DRAMA','PAGE_VIEW','PLAY','WATCH_ENDED','WATCH_EXIT',"+
            "'COIN_PAYWALL','TIME_PAYWALL','UNLOCK','BATCH_UNLOCK') OR "+
            "(a.event_name IN ('CHECKOUT','RECHARGE','SUBSCRIBE','PAYMENT') AND EXISTS ("+
            "SELECT 1 FROM nova_payment_order o WHERE o.id=a.content_id AND o.subject=a.subject AND "+revenue.orderCondition("o")+")))";
    }

    /** Read-only local payment history. Failed renewals have no order until paid. */
    @Override
    public Map<String,Object> consumptionPage(String subject,String type,int page,int size,RevenueAccess revenue) {
        if(!revenue.allowsRenewals() && "RENEWAL".equals(type))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要管理员登录");
        requireUser(subject);Pagination.validate(page,size);
        if(!Arrays.asList("ALL","INITIAL","RENEWAL").contains(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"消费类型无效");
        String sql=consumptionSelect(revenue);
        String where="ALL".equals(type)?"":" WHERE charge_type=?";
        List<Object> args=new ArrayList<>();
        args.add(subject);
        if(revenue.allowsRenewals())args.add(subject);
        if(!"ALL".equals(type))args.add(type);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM ("+sql+") history"+where,Long.class,args.toArray());
        page=Pagination.current(page,size,total);
        args.add(size);args.add((page-1)*size);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM ("+sql+") history"+where+" ORDER BY created_at DESC,record_id DESC LIMIT ? OFFSET ?",args.toArray());
        if(revenue.allowsRenewals())for(Map<String,Object> row:rows){Object cancel=row.get("cancel_at_period_end");row.put("cancel_at_period_end",Boolean.TRUE.equals(cancel)||(cancel instanceof Number&&((Number)cancel).intValue()!=0));}
        Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",size);
        out.put("items",AdminTime.utcRows(rows,"created_at","order_created_at","paid_at","failed_at","next_retry_at","period_end"));return out;
    }

    private String consumptionSelect(RevenueAccess revenue) {
        boolean admin=revenue.allowsRenewals();
        String failure=admin?"last_failure.stage<>'RENEWAL'":SubmittedCardPayment.nonRenewalFailure("last_failure");
        String orders="SELECT CONCAT('order:',o.id) AS record_id,o.id AS order_id,o.charge_type,o.title,o.kind,o.price_minor AS amount_minor,o.currency,o.mode,"+
            "CASE WHEN o.status='PENDING' AND o.expires_at<=UTC_TIMESTAMP() THEN 'EXPIRED' WHEN o.status='PENDING' AND f.id IS NOT NULL THEN 'FAILED' ELSE o.status END AS status,"+
            "COALESCE(i.id,'') AS invoice_id,"+
            (admin?"COALESCE(i.subscription_id,c.subscription_id,'') AS subscription_id,s.status AS subscription_status,s.cancel_at_period_end,s.period_end,":"")+
            "o.created_at,o.paid_at,f.happened_at AS failed_at,"+(admin?"f.next_retry_at,":"")+
            "f.code,f.decline_code,f.reason AS failure_reason,o.created_at AS order_created_at,o.currency AS order_currency "+
            "FROM nova_payment_order o LEFT JOIN nova_stripe_invoice i ON i.order_id=o.id "+
            (admin?"LEFT JOIN nova_stripe_checkout c ON c.order_id=o.id ":"")+
            "LEFT JOIN nova_payment_failure f ON f.id=(SELECT last_failure.id FROM nova_payment_failure last_failure WHERE last_failure.order_id=o.id AND "+failure+
            " AND last_failure.source='STRIPE' AND (last_failure.subject IS NULL OR last_failure.subject=o.subject) ORDER BY last_failure.happened_at DESC,last_failure.id DESC LIMIT 1) AND o.status<>'PAID' "+
            (admin?"LEFT JOIN nova_stripe_subscription s ON s.id=COALESCE(i.subscription_id,c.subscription_id) AND s.subject=o.subject ":"")+
            "WHERE o.subject=?";
        if(!admin)return orders+" AND "+revenue.orderCondition("o");
        String newer=" AND NOT EXISTS (SELECT 1 FROM nova_payment_failure newer WHERE newer.order_id=f.order_id AND newer.environment=f.environment AND newer.invoice_id=f.invoice_id AND newer.source='STRIPE' AND newer.stage='RENEWAL' AND newer.event_type IN ('invoice.payment_failed','invoice.payment_action_required') AND (newer.happened_at>f.happened_at OR (newer.happened_at=f.happened_at AND newer.id>f.id)))";
        return orders+" UNION ALL "+
            "SELECT CONCAT('invoice:',f.environment,':',f.invoice_id),o.id,'RENEWAL',o.title,o.kind,"+
            "COALESCE(f.amount_minor,o.renewal_price_minor,o.price_minor),COALESCE(NULLIF(f.currency,''),o.currency),o.mode,"+
            "CASE WHEN f.event_type='invoice.payment_action_required' THEN 'REQUIRES_ACTION' ELSE 'FAILED' END,"+
            "f.invoice_id,f.subscription_id,s.status,s.cancel_at_period_end,s.period_end,"+
            "(SELECT MIN(first_failure.happened_at) FROM nova_payment_failure first_failure WHERE first_failure.order_id=f.order_id AND first_failure.invoice_id=f.invoice_id AND first_failure.environment=f.environment AND first_failure.source='STRIPE' AND first_failure.stage='RENEWAL'),"+
            "NULL,f.happened_at,f.next_retry_at,f.code,f.decline_code,f.reason,o.created_at,o.currency "+
            "FROM nova_payment_failure f JOIN nova_payment_order o ON o.id=f.order_id "+
            "LEFT JOIN nova_stripe_subscription s ON s.id=f.subscription_id AND s.subject=o.subject AND s.environment=f.environment "+
            "WHERE o.subject=? AND (f.subject IS NULL OR f.subject=o.subject) AND f.source='STRIPE' AND f.stage='RENEWAL' "+
            "AND f.event_type IN ('invoice.payment_failed','invoice.payment_action_required') AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$'"+newer+
            " AND NOT EXISTS (SELECT 1 FROM nova_stripe_invoice paid_invoice JOIN nova_payment_order paid_order ON paid_order.id=paid_invoice.order_id WHERE paid_invoice.id=f.invoice_id AND paid_order.subject=o.subject)";
    }

    private String activitySelect() {
        return "SELECT a.id,a.event_name,a.content_id,a.created_at,w.drama_id,w.episode_number,w.position_seconds,w.duration_seconds,w.watched_seconds,w.exit_reason,d.title AS drama_title FROM nova_account_activity a LEFT JOIN nova_watch_session w ON w.id=a.watch_session_id LEFT JOIN nova_drama d ON d.id=w.drama_id";
    }

}
