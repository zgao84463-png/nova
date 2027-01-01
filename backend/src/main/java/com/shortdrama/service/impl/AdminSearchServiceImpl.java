package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.*;
import static com.shortdrama.utils.AdminSearchFilters.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.TranscodeJobEntity;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 管理列表的结构化筛选，条件在计数和分页前应用。只读，不触发支付或任务。 */
@Service("adminSearchService")
public class AdminSearchServiceImpl implements AdminSearchService {
    private final JdbcTemplate jdbc;
    private final TranscodeJobDao jobs;
    public AdminSearchServiceImpl(JdbcTemplate jdbc,TranscodeJobDao jobs){this.jdbc=jdbc;this.jobs=jobs;}

    @Override
    public Map<String,Object> users(Map<String,String> values,RevenueAccess revenue){
        int page=integer(values,"page",1),size=integer(values,"size",20);Pagination.validate(page,size);
        String q=text(values,"q"),status=choice(values,"status","ACTIVE","DISABLED"),kind=choice(values,"accountKind","GUEST","EMAIL","GOOGLE"),paid=choice(values,"paid","yes","no","live");
        LocalDate from=date(values,"from"),to=date(values,"to");if(from!=null&&to!=null&&to.isBefore(from))bad("结束日期不能早于开始日期");
        String where=" WHERE 1=1";List<Object> args=new ArrayList<>();
        // 搜索时转换 ASCII subject，避免中文/emoji 与 ascii_bin 执行 LIKE 发生字符集冲突。
        if(!q.isEmpty()){where+=" AND (u.display_name LIKE ? ESCAPE '!' OR u.email LIKE ? ESCAPE '!' OR CONVERT(u.subject USING utf8mb4) COLLATE utf8mb4_bin LIKE ? ESCAPE '!'";
            for(int i=0;i<3;i++)args.add(pattern(q));
            if(q.matches("[A-Za-z0-9_-]{8,80}")) {
                where+=" OR EXISTS(SELECT 1 FROM nova_payment_order order_lookup WHERE order_lookup.id=? AND order_lookup.subject=u.subject AND "+revenue.orderCondition("order_lookup")+")";
                args.add(q);
            }
            where+=")";
        }
        if(!status.isEmpty()){where+=" AND u.status=?";args.add(status);}
        if(!kind.isEmpty()){where+=" AND u.account_kind=?";args.add(kind);}
        if(from!=null){where+=" AND "+RegistrationSql.UTC+">=?";args.add(AdminTime.utcStart(from));}
        if(to!=null){where+=" AND "+RegistrationSql.UTC+"<?";args.add(AdminTime.utcStart(to.plusDays(1)));}
        if("live".equals(paid))where+=ManualAttributionServiceImpl.paid(revenue);
        else if(!paid.isEmpty())where+=" AND "+("no".equals(paid)?"NOT ":"")+"EXISTS (SELECT 1 FROM nova_payment_order o WHERE o.subject=u.subject AND o.status='PAID' AND "+revenue.orderCondition("o")+")";
        String owner=choice(values,"attribution","missing","manual");
        if("missing".equals(owner))where+=ManualAttributionServiceImpl.unassigned(revenue)+ManualAttributionServiceImpl.paid(revenue);
        if("manual".equals(owner))where+=" AND EXISTS(SELECT 1 FROM nova_manual_attribution m WHERE m.subject=u.subject)";
        long total=jdbc.queryForObject("SELECT COUNT(*)"+RegistrationSql.USERS+where,Long.class,args.toArray());page=Pagination.current(page,size,total);args.add(size);args.add((page-1)*size);
        List<Map<String,Object>> items=jdbc.queryForList("SELECT page_users.*,TIMESTAMPADD(SECOND,UNIX_TIMESTAMP(page_users.created_at),'1970-01-01 00:00:00') AS formal_at,op.name AS owner_name,recent.name AS active_operator_name,signup_op.name AS registration_operator_name,"+
            "(SELECT GROUP_CONCAT(DISTINCT CASE WHEN po.mode='mock' THEN '模拟' WHEN po.mode='stripe_test' THEN '沙盒' WHEN po.price_minor>0 THEN '正式到账' ELSE '零金额' END SEPARATOR '、') "+
            "FROM nova_payment_order po WHERE po.subject=page_users.subject AND po.status='PAID' AND "+revenue.orderCondition("po")+") AS paid_environments,"+
            "signup_link.traffic_id AS registration_traffic_id,"+
            "CASE WHEN m.subject IS NULL AND signup.id IS NOT NULL AND (reg.id IS NULL OR signup.id<>reg.visit_id OR reg.content_id='guest_checkout') THEN 1 ELSE 0 END registration_inferred,"+
            (revenue.allowsRenewals()?"m.assigned_at,m.assigned_by,m.reason AS assignment_reason,m.drama_id AS assigned_drama,m.order_count AS assigned_orders,":"")+
            "CASE WHEN m.subject IS NOT NULL THEN 'manual' WHEN c.subject IS NOT NULL OR au.subject IS NOT NULL THEN 'linked' ELSE '' END AS attribution"+
            " FROM ("+RegistrationSql.USER_LIST+where+RegistrationSql.USER_SORT+") page_users"+
            " LEFT JOIN nova_manual_attribution m ON m.subject=page_users.subject"+
            " LEFT JOIN nova_marketing_cohort c ON c.subject=page_users.subject"+
            " LEFT JOIN nova_ad_user au ON au.subject=page_users.subject"+
            RegistrationSql.touchJoins("page_users","au")+
            " LEFT JOIN nova_ad_link signup_link ON signup_link.id=COALESCE(m.link_id,signup.link_id)"+
            " LEFT JOIN nova_ad_operator signup_op ON signup_op.id=signup_link.operator_id"+
            " LEFT JOIN nova_ad_visit av ON av.id=au.first_visit LEFT JOIN nova_ad_link al ON al.id=av.link_id"+
            " LEFT JOIN nova_ad_operator op ON op.id=COALESCE(m.operator_id,c.operator_id,al.operator_id)"+
            " LEFT JOIN nova_ad_visit latest ON latest.id=au.last_visit AND latest.created_at>=UTC_TIMESTAMP(3)-INTERVAL 7 DAY"+
            " LEFT JOIN nova_ad_visitor consented ON consented.id=latest.visitor_id AND consented.consent=TRUE"+
            " LEFT JOIN nova_ad_link active_link ON active_link.id=latest.link_id AND consented.id IS NOT NULL AND active_link.enabled=TRUE AND active_link.deleted=FALSE"+
            " LEFT JOIN nova_ad_operator recent ON recent.id=active_link.operator_id"+
            " ORDER BY page_users.registered_at DESC,page_users.created_at DESC,page_users.subject",args.toArray());
        return result(AdminTime.utcRows(items,"registered_at","assigned_at","formal_at"),total,page,size,"pageSize");
    }
    @Override
    public Map<String,Object> jobs(Map<String,String> values){
        int page=integer(values,"page",1),size=integer(values,"size",20),drama=integer(values,"dramaId",0);Pagination.validate(page,size);if(drama<0)bad("短剧编号无效");
        String q=text(values,"q"),status=choice(values,"status","UPLOADING","QUEUED","PROCESSING","COMPLETED","FAILED");
        LocalDate from=date(values,"from"),to=date(values,"to");if(from!=null&&to!=null&&to.isBefore(from))bad("结束日期不能早于开始日期");
        QueryWrapper<TranscodeJobEntity> filter=new QueryWrapper<>();
        if(!q.isEmpty())filter.and(w->w.apply("title LIKE {0} ESCAPE '!'",pattern(q)).or().apply("original_name LIKE {0} ESCAPE '!'",pattern(q)).or().apply("CAST(id AS CHAR) = {0}",q));
        if(!status.isEmpty())filter.eq("status",status);if(drama>0)filter.eq("drama_id",drama);
        if(from!=null)filter.apply("UNIX_TIMESTAMP(created_at)>={0}",AdminTime.epochStart(from));if(to!=null)filter.apply("UNIX_TIMESTAMP(created_at)<{0}",AdminTime.epochStart(to.plusDays(1)));
        long total=jobs.selectCount(filter);page=Pagination.current(page,size,total);
        return result(jobs.selectList(filter.orderByDesc("id").last("LIMIT "+size+" OFFSET "+((page-1)*size))),total,page,size,"size");
    }
}
