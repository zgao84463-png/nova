package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MarketingSpendEntryServiceImpl implements MarketingSpendEntryService {
    private final JdbcTemplate jdbc;
    private final MarketingAnalyticsService analytics;
    public MarketingSpendEntryServiceImpl(JdbcTemplate jdbc,MarketingAnalyticsService analytics){this.jdbc=jdbc;this.analytics=analytics;}
    private static ResponseStatusException bad(String s){return new ResponseStatusException(HttpStatus.BAD_REQUEST,s);}
    private static String text(Object v){return v==null?"":v.toString().trim();}
    private static Map<String,Object> map(Object... v){Map<String,Object> r=new LinkedHashMap<>();for(int i=0;i<v.length;i+=2)r.put(v[i].toString(),v[i+1]);return r;}
    private long owner(Object v,Long scope){try{long id=scope==null?Long.parseLong(text(v)):scope;if(id<=0)throw bad("请选择归属投手");return id;}catch(NumberFormatException e){throw bad("请选择归属投手");}}
    private LocalDate date(Object v){try{LocalDate d=LocalDate.parse(text(v));if(d.isBefore(LocalDate.of(2000,1,2))||!d.isBefore(AdminTime.today()))throw bad("消耗日期请选择昨天或更早日期（UTC−7）");return d;}catch(java.time.format.DateTimeParseException e){throw bad("消耗日期无效");}}
    private long money(Object v){try{BigDecimal n=new BigDecimal(text(v));if(n.signum()<0||n.compareTo(new BigDecimal("100000000"))>0)throw bad("消耗必须为 0 至 100000000 的非负数字");return n.movePointRight(2).longValueExact();}catch(NumberFormatException|ArithmeticException e){throw bad("消耗必须为非负数字，最多两位小数");}}
    private String account(Object v){String s=text(v);if(s.isEmpty()||s.length()>100||s.matches("(?s).*[\\r\\n\\t].*"))throw bad("广告账户 ID 无效");return s;}
    private Long total(long owner,String account,LocalDate d){List<Long> rows=jdbc.queryForList("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND account_id=? AND spend_day=? AND currency='USD'",Long.class,owner,account,d);return rows.isEmpty()?null:rows.get(0);}
    private Long earlierTotal(long owner,String account,LocalDate before){
        List<Long> rows=jdbc.queryForList("SELECT total_minor FROM nova_marketing_account_total "+
            "WHERE operator_id=? AND account_id=? AND currency='USD' AND spend_day<? ORDER BY spend_day DESC LIMIT 1",
            Long.class,owner,account,before);
        return rows.isEmpty()?null:rows.get(0);
    }
    private boolean baseline(long owner,String account,LocalDate d){return jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=? AND spend_day=? AND currency='USD' AND is_baseline=TRUE",Integer.class,owner,account,d)>0;}
    private String amount(long minor){return BigDecimal.valueOf(minor,2).toPlainString();}
    private void snapshot(long owner,String account,LocalDate d,long total,boolean baseline){jdbc.update("INSERT INTO nova_marketing_account_total(operator_id,account_id,spend_day,currency,total_minor,is_baseline,updated_at) VALUES (?,?,?,'USD',?,?,UTC_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE total_minor=VALUES(total_minor),is_baseline=VALUES(is_baseline),updated_at=VALUES(updated_at)",owner,account,d,total,baseline);}
    private void actual(long owner,String account,LocalDate d,long amount){jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,account_id,currency,amount_minor,updated_at) VALUES (?,?,'ACCOUNT',?,?,'USD',?,UTC_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE amount_minor=VALUES(amount_minor),updated_at=VALUES(updated_at)",owner,d,account,account,amount);}
    private void renameAccount(long owner,String original,String replacement) {
        boolean occupied=Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM nova_marketing_account_total WHERE operator_id=? AND account_id=? AND currency='USD') "+
            "OR EXISTS(SELECT 1 FROM nova_marketing_spend WHERE operator_id=? AND dimension='ACCOUNT' AND (account_id=? OR resource_id=?) AND currency='USD')",
            Boolean.class,owner,replacement,owner,replacement,replacement));
        if(occupied)throw new ResponseStatusException(HttpStatus.CONFLICT,"目标广告账户已有消耗记录，请使用其他 ID");
        jdbc.update("UPDATE nova_marketing_account_total SET account_id=?,updated_at=UTC_TIMESTAMP(3) WHERE operator_id=? AND account_id=? AND currency='USD'",replacement,owner,original);
        jdbc.update("UPDATE nova_marketing_spend SET account_id=?,resource_id=?,updated_at=UTC_TIMESTAMP(3) WHERE operator_id=? AND dimension='ACCOUNT' AND account_id=? AND currency='USD'",replacement,replacement,owner,original);
        jdbc.update("UPDATE nova_marketing_spend SET account_id=?,updated_at=UTC_TIMESTAMP(3) WHERE operator_id=? AND dimension='DRAMA' AND account_id=? AND currency='USD'",replacement,owner,original);
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> entry(Map<String,String> q,Long scope){
        long owner=owner(q.get("operatorId"),scope);LocalDate d=date(q.getOrDefault("day",AdminTime.today().minusDays(1).toString()));
        List<Map<String,Object>> accounts=jdbc.queryForList("SELECT a.account_id accountId,MAX(CASE WHEN a.spend_day=? AND a.is_baseline=FALSE THEN a.total_minor END) totalMinor,MAX(CASE WHEN a.spend_day=? AND a.is_baseline=TRUE THEN a.total_minor END) baselineMinor,MAX(CASE WHEN a.spend_day=? THEN a.total_minor END) previousMinor FROM nova_marketing_account_total a WHERE a.operator_id=? AND a.currency='USD' AND a.spend_day IN (?,?) GROUP BY a.account_id ORDER BY a.account_id",d,d,d.minusDays(1),owner,d,d.minusDays(1));
        List<Map<String,Object>> priorTotals=jdbc.queryForList(
            "SELECT a.account_id accountId,CAST(a.spend_day AS CHAR) day,a.total_minor totalMinor "+
            "FROM nova_marketing_account_total a JOIN (SELECT account_id,MAX(spend_day) spend_day "+
            "FROM nova_marketing_account_total WHERE operator_id=? AND currency='USD' AND spend_day<=? GROUP BY account_id) latest "+
            "ON latest.account_id=a.account_id AND latest.spend_day=a.spend_day "+
            "WHERE a.operator_id=? AND a.currency='USD' AND a.spend_day<? ORDER BY a.account_id",
            owner,d.minusDays(1),owner,d.minusDays(1));
        List<Map<String,Object>> dramas=jdbc.queryForList("SELECT drama_id dramaId,account_id accountId,amount_minor amountMinor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='DRAMA' AND currency='USD' ORDER BY drama_id",owner,d);
        boolean demo=DemoDataSourceContext.isDemo();
        String source="SELECT history.account_id FROM ("+
            "SELECT TRIM(account) AS account_id FROM nova_ad_link WHERE operator_id=? "+
            "UNION SELECT account_id FROM nova_marketing_spend WHERE operator_id=? "+
            "UNION SELECT account_id FROM nova_marketing_cohort WHERE operator_id=? "+
            "UNION SELECT account_id FROM nova_marketing_account_total WHERE operator_id=?"+
            ") history WHERE history.account_id<>''";
        List<String> history=demo
            ?jdbc.queryForList(source+" ORDER BY history.account_id",String.class,owner,owner,owner,owner)
            :jdbc.queryForList(source+" AND NOT EXISTS (SELECT 1 FROM nova_marketing_hidden_account hidden WHERE hidden.operator_id=? AND hidden.account_id=history.account_id) ORDER BY history.account_id",
                String.class,owner,owner,owner,owner,owner);
        return map("operatorId",owner,"day",d.toString(),"accounts",accounts,"priorTotals",priorTotals,"dramas",dramas,"historyAccounts",history,"canManageHistory",!demo);
    }
    @Override @Transactional public void hideAccount(Map<String,String> q,Long scope){
        long owner=owner(q.get("operatorId"),scope);
        String account=account(q.get("accountId"));
        if(jdbc.queryForList("SELECT id FROM nova_ad_operator WHERE id=?",owner).isEmpty())throw bad("投手不存在");
        jdbc.update("INSERT INTO nova_marketing_hidden_account(operator_id,account_id) VALUES (?,?) ON DUPLICATE KEY UPDATE account_id=VALUES(account_id)",owner,account);
    }
    @SuppressWarnings("unchecked") private List<Map<String,Object>> rows(Object v){if(!(v instanceof List)||((List<?>)v).size()>100)throw bad("每类最多录入 100 条");for(Object r:(List<?>)v)if(!(r instanceof Map))throw bad("录入行格式无效");return (List<Map<String,Object>>)v;}
    private ResponseStatusException changed(String label) {
        return new ResponseStatusException(HttpStatus.CONFLICT,label+"已变化，请核对最新数据后再保存。旧版表单请刷新页面。");
    }

    // Historical /spend entries have a daily amount but no cumulative
    // snapshot. Backfill the snapshot only if it explains the existing ledger.
    private boolean matchesDailyLedger(long owner,String id,LocalDate day,Long current,Long previous) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT amount_minor,resource_id,account_id FROM nova_marketing_spend "+
            "WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT' AND currency='USD' "+
            "AND (resource_id=? OR account_id=?) FOR UPDATE",owner,day,id,id);
        if(rows.isEmpty())return false;
        Map<String,Object> saved=rows.get(0);
        String label="账户 "+id+" 在 "+day;
        if(rows.size()!=1 || !id.equalsIgnoreCase(text(saved.get("resource_id"))) || !id.equalsIgnoreCase(text(saved.get("account_id"))))
            throw new ResponseStatusException(HttpStatus.CONFLICT,label+" 的旧日账标识不一致，请先核对广告账户。");
        long recorded=((Number)saved.get("amount_minor")).longValue();
        if(current==null || previous==null || current-previous!=recorded)
            throw new ResponseStatusException(HttpStatus.CONFLICT,label+" 已有日消耗 "+amount(recorded)+
                " USD，请先补齐 "+day.minusDays(1)+" 和 "+day+" 的累计，差额须与旧日账一致。");
        return true;
    }

    // All spend writers take the operator lock first. Compare the form's snapshot
    // before renaming accounts or writing any ledger, including newly inserted rows.
    private void checkAccount(long owner,LocalDate day,String id,Map<String,Object> row,
                              Set<String> preserveCurrent,Set<String> preservePrevious) {
        Long total=total(owner,id,day);
        Long previous=total(owner,id,day.minusDays(1));
        boolean base=total!=null && baseline(owner,id,day);
        if(row.containsKey("expectedTotalMinor")) {
            if(!text(total).equals(text(row.get("expectedTotalMinor"))) ||
                    base!=Boolean.TRUE.equals(row.get("expectedBaseline")))
                throw changed("账户 "+id+" 当日累计");
            if(!row.containsKey("expectedPreviousMinor") || !text(previous).equals(text(row.get("expectedPreviousMinor"))))
                throw changed("账户 "+id+" 前一日累计");
        } else if(total!=null || (previous!=null && !text(row.get("previousTotal")).isEmpty()
                && previous.longValue()!=money(row.get("previousTotal")))) {
            throw changed("账户 "+id+" 累计");
        }
        if(!text(row.get("originalAccountId")).isEmpty() && (total==null||base))
            throw changed("原广告账户 "+id);
        Long basis=previous;
        if(previous==null || Boolean.TRUE.equals(row.get("correctPrevious"))) {
            basis=text(row.get("previousTotal")).isEmpty()?null:money(row.get("previousTotal"));
            if(previous==null && matchesDailyLedger(owner,id,day.minusDays(1),basis,total(owner,id,day.minusDays(2))))
                preservePrevious.add(id);
        }
        if((total==null || base) && matchesDailyLedger(owner,id,day,money(row.get("total")),basis))
            preserveCurrent.add(id);
    }

    private void checkDrama(long owner,LocalDate day,Map<String,Object> row) {
        String id;
        try { id=Integer.toString(Integer.parseInt(text(row.get("dramaId")))); }
        catch(NumberFormatException e) { throw bad("剧集编号无效"); }
        List<Map<String,Object>> saved=jdbc.queryForList("SELECT amount_minor,account_id FROM nova_marketing_spend "+
            "WHERE operator_id=? AND spend_day=? AND dimension='DRAMA' AND resource_id=? AND currency='USD'",
            owner,day,id);
        if(saved.isEmpty()) {
            if(row.get("expectedAmountMinor")!=null)throw changed("剧集 "+id+" 消耗");
        } else if(!text(saved.get(0).get("amount_minor")).equals(text(row.get("expectedAmountMinor"))) ||
                  !text(saved.get(0).get("account_id")).equalsIgnoreCase(text(row.get("accountId")))) {
            throw changed("剧集 "+id+" 消耗或归属");
        }
    }

    @Override @Transactional public Map<String,Object> save(Map<String,Object> v,Long scope){
        long owner=owner(v.get("operatorId"),scope);LocalDate d=date(v.get("day"));
        if(jdbc.queryForList("SELECT id FROM nova_ad_operator WHERE id=? FOR UPDATE",owner).isEmpty())throw bad("投手不存在");
        List<Map<String,Object>> accounts=rows(v.get("accounts")),dramas=rows(v.get("dramas"));if(accounts.isEmpty()&&dramas.isEmpty())throw bad("请至少填写一条消耗");
        Set<String> seen=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Map<String,String> renamed=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> preserveCurrent=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> preservePrevious=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(Map<String,Object> row:accounts){
            String id=account(row.get("accountId"));
            if(!seen.add(id))throw bad("广告账户重复，请合并录入");
            String original=text(row.get("originalAccountId"));
            checkAccount(owner,d,original.isEmpty()?id:account(original),row,preserveCurrent,preservePrevious);
            if(original.isEmpty())continue;
            if(!original.equalsIgnoreCase(id)&&renamed.putIfAbsent(original,id)!=null)
                throw bad("同一广告账户只能修改一次");
        }
        for(Map<String,Object> row:dramas)checkDrama(owner,d,row);
        for(Map.Entry<String,String> change:renamed.entrySet()){
            if(seen.contains(change.getKey()))throw bad("更正的原广告账户 ID 与本次录入的 ID 重复");
            renameAccount(owner,change.getKey(),change.getValue());
        }
        for(Map<String,Object> a:accounts){
            String id=account(a.get("accountId"));long current=money(a.get("total"));Long previous=total(owner,id,d.minusDays(1));
            boolean correcting=Boolean.TRUE.equals(a.get("correctPrevious"));
            if(correcting){
                if(previous==null||!text(previous).equals(text(a.get("expectedPreviousMinor"))))throw new ResponseStatusException(HttpStatus.CONFLICT,"前一日累计已变化，请核对后重新保存");
                long corrected=money(a.get("previousTotal"));Long before=total(owner,id,d.minusDays(2));boolean isBaseline=baseline(owner,id,d.minusDays(1));
                Long earlier=before==null?earlierTotal(owner,id,d.minusDays(1)):before;
                if(earlier!=null&&corrected<earlier)throw bad("前一天累计不能低于更早的已保存累计 "+amount(earlier));
                if(!isBaseline&&before==null)throw bad("前一日已有实际消耗，但缺少 "+d.minusDays(2)+" 累计，请先补录该日累计及其基准后再修正");
                if(corrected>current)throw bad("修正后的前一日累计不能高于当日累计，请同时调整当日累计总消耗");
                snapshot(owner,id,d.minusDays(1),corrected,isBaseline);if(!isBaseline)actual(owner,id,d.minusDays(1),corrected-before);previous=corrected;
            }
            if(previous==null){if(text(a.get("previousTotal")).isEmpty())throw bad("账户 "+id+" 缺少前一日累计总消耗，请补填基准");previous=money(a.get("previousTotal"));
                Long before=total(owner,id,d.minusDays(2));
                Long earlier=before==null?earlierTotal(owner,id,d.minusDays(1)):before;
                if(earlier!=null&&previous<earlier)throw bad("基准不能低于更早的已保存累计 "+amount(earlier));
                String original=text(a.get("originalAccountId"));
                snapshot(owner,id,d.minusDays(1),previous,!preservePrevious.contains(original.isEmpty()?id:original));
            }
            if(current<previous)throw bad("账户 "+id+" 当日累计不能低于前一日累计");
            List<Map<String,Object>> next=jdbc.queryForList("SELECT total_minor,is_baseline FROM nova_marketing_account_total WHERE operator_id=? AND account_id=? AND spend_day=? AND currency='USD'",owner,id,d.plusDays(1));
            if(!next.isEmpty()&&current>((Number)next.get(0).get("total_minor")).longValue())throw bad(d+" 累计不能高于 "+d.plusDays(1)+" 已保存累计 "+amount(((Number)next.get(0).get("total_minor")).longValue())+"，请先核正下一天累计");
            snapshot(owner,id,d,current,false);
            if(!preserveCurrent.contains(id))actual(owner,id,d,current-previous);
            if(!next.isEmpty()&&!Boolean.TRUE.equals(next.get(0).get("is_baseline"))&& !"1".equals(text(next.get(0).get("is_baseline"))))actual(owner,id,d.plusDays(1),((Number)next.get(0).get("total_minor")).longValue()-current);
        }
        seen.clear();
        for(Map<String,Object> row:dramas){
            String id=text(row.get("dramaId"));
            if(!seen.add(id))throw bad("剧集重复，请合并录入");
            String accountId=text(row.get("accountId"));
            Map<String,Object> spend=map("operatorId",owner,"day",d.toString(),"dimension","DRAMA","dramaId",id,
                "accountId",renamed.getOrDefault(accountId,accountId),"amount",row.get("amount"),"currency","USD");
            analytics.recordSpend(spend,scope);
        }
        long accountSum=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT' AND currency='USD'",Long.class,owner,d);
        long dramaSum=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='DRAMA' AND currency='USD'",Long.class,owner,d);
        Map<String,String> query=new HashMap<>();query.put("operatorId",String.valueOf(owner));query.put("day",d.toString());
        return map("message","填写成功，已更新当日看板","accountSpendMinor",accountSum,"dramaSpendMinor",dramaSum,"differenceMinor",accountSum-dramaSum,"entry",entry(query,scope));
    }
}
