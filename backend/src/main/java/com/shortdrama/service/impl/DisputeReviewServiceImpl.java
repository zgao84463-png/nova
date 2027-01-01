package com.shortdrama.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.*;
import com.shortdrama.service.DisputeReviewService;
import com.shortdrama.service.SubmittedCardPayment;
import com.shortdrama.utils.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import static com.shortdrama.service.impl.DisputeSync.*;

@Service
public class DisputeReviewServiceImpl implements DisputeReviewService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final DisputeSync sync;
    private static final String USER="dispute-review";
    private final BCryptPasswordEncoder passwords=new BCryptPasswordEncoder(11);
    private final SecureRandom random=new SecureRandom();
    private final Map<String,long[]> sessions=Collections.synchronizedMap(new LinkedHashMap<>());
    public DisputeReviewServiceImpl(JdbcTemplate jdbc,ObjectMapper json,DisputeSync sync){this.jdbc=jdbc;this.json=json;this.sync=sync;}
    private SiteWorkspaceContext.Scope primary(){
        if(DemoDataSourceContext.isDemo())throw denied();
        return SiteWorkspaceContext.use(BillingSites.PRIMARY);
    }
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Review sign-in required");}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid dispute filter");}
    private String secret(int size){
        byte[] bytes=new byte[size];random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private Map<String,Object> credential(){
        List<Map<String,Object>> data=jdbc.queryForList("SELECT * FROM nova_dispute_access WHERE id=1");
        return data.isEmpty()?Collections.emptyMap():data.get(0);
    }
    @Override public Map<String,Object> access(){
        try(SiteWorkspaceContext.Scope unused=primary()){
            Map<String,Object> c=credential(),out=new LinkedHashMap<>();
            out.put("username",USER);out.put("enabled",number(c.get("expires"))>now());
            out.put("expires",c.get("expires"));out.put("lastLogin",c.get("last_login"));
            return out;
        }
    }
    @Override public synchronized Map<String,Object> configure(boolean enable){
        try(SiteWorkspaceContext.Scope unused=primary()){
            String pass=enable?secret(21):"";
            jdbc.update("INSERT INTO nova_dispute_access(id,password_hash,version_no,expires,changed) VALUES(1,?,1,?,?)"+
                " ON DUPLICATE KEY UPDATE password_hash=VALUES(password_hash),version_no=version_no+1,expires=VALUES(expires),changed=VALUES(changed),last_login=NULL",
                enable?passwords.encode(pass):"",enable?now()+30L*86400:0,now());
            sessions.clear();
            Map<String,Object> out=access();
            if(enable)out.put("password",pass);
            return out;
        }
    }
    @Override public String login(String name,String password){
        try(SiteWorkspaceContext.Scope unused=primary()){
            Map<String,Object> c=credential();
            if(!USER.equals(name)||password==null||!password.matches("[A-Za-z0-9_-]{28}")||number(c.get("expires"))<=now()
                ||!passwords.matches(password,str(c.get("password_hash"))))throw denied();
            String token=secret(32);long version=number(c.get("version_no"));
            jdbc.update("UPDATE nova_dispute_access SET last_login=? WHERE id=1 AND version_no=?",now(),version);
            synchronized(sessions){
                sessions.values().removeIf(session->session[1]<=now());
                if(sessions.size()>=32)sessions.remove(sessions.keySet().iterator().next());
                sessions.put(token,new long[]{version,now()+3600});
            }
            return token;
        }
    }
    @Override public void authorize(String token){
        long[] session=sessions.get(token);
        if(session==null||session[1]<=now())throw denied();
        try(SiteWorkspaceContext.Scope unused=primary()){
            if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_dispute_access WHERE id=1 AND version_no=? AND expires>?",Integer.class,session[0],now())!=1)throw denied();
        }
    }
    @Override public void logout(String token){sessions.remove(token);}
    @Override public boolean synchronize(){return sync.start();}
    private static String shortId(Object value){
        String s=str(value);return s.length()>10?"…"+s.substring(s.length()-10):"…"+s.substring(Math.min(3,s.length()));
    }
    private static final String FIELDS="case_key,site,status,reason,brand,case_type,created,due,amount,currency,seen";
    private static final String OPEN="('warning_needs_response','needs_response','appeal_needs_response')";
    private Map<String,Object> view(Map<String,Object> row,boolean admin){
        Map<String,Object> result=new LinkedHashMap<>();
        for(String name:FIELDS.split(","))result.put(name,row.get(name));
        result.put("reference",admin?row.get("dispute_id"):shortId(row.get("dispute_id")));
        if(admin)for(String k:Arrays.asList("order_id","charge_id","payment_intent","invoice_id"))result.put(k,row.get(k));
        return result;
    }
    private String visibleCases(boolean admin, List<Object> args) {
        if (admin) return " WHERE 1=1";
        // The feed lives in the primary schema, but a payment belongs to its original site.
        StringJoiner allowed = new StringJoiner(" OR ", " WHERE (", ")");
        for (String site : SiteWorkspaceContext.sites()) {
            String schema = SiteWorkspaceContext.databases().get(site);
            String prefix = schema==null ? "" : "`"+schema+"`.";
            args.add(site);
            allowed.add("(d.site=? AND EXISTS (SELECT 1 FROM "+prefix+"nova_payment_order o" +
                " WHERE o.id=CAST(d.order_id AS BINARY) AND o.mode='stripe' AND "+SubmittedCardPayment.activePurchase("o",prefix)+
                ") AND NOT EXISTS (SELECT 1 FROM "+prefix+"nova_stripe_invoice i WHERE i.id=CAST(d.invoice_id AS BINARY)"+
                " AND i.billing_reason IN ('subscription_cycle','subscription_update')))");
        }
        return allowed.toString();
    }

    @Override public Map<String,Object> list(Map<String,String> f,boolean admin){
        try(SiteWorkspaceContext.Scope unused=primary()){
            if(!sync.connected())return Collections.singletonMap("informationOnly",true);
            int page;
            try{page=Integer.parseInt(f.getOrDefault("page","1"));}catch(NumberFormatException e){throw bad();}
            if(page<1||page>1000000)throw bad();
            List<Object> scopeArgs=new ArrayList<>();
            String visible=visibleCases(admin,scopeArgs);
            String where=visible;
            List<Object> args=new ArrayList<>(scopeArgs);
            String q=f.getOrDefault("q","").trim();
            if(q.length()>128)throw bad();
            if(!q.isEmpty()){
                where+=" AND (LOCATE(?,dispute_id)>0 OR LOCATE(?,reason)>0 OR LOCATE(?,brand)>0"+
                    (admin?" OR LOCATE(?,order_id)>0 OR LOCATE(?,charge_id)>0 OR LOCATE(?,payment_intent)>0 OR LOCATE(?,invoice_id)>0":"")+")";
                for(int i=0;i<(admin?7:3);i++)args.add(q.replace("…",""));
            }
            for(String k:Arrays.asList("status","brand","site","case_type","reason")){
                String value=f.getOrDefault(k,"");
                if(value.isEmpty())continue;
                if(value.length()>128)throw bad();
                if(k.equals("status")&&value.equals("action"))where+=" AND status IN "+OPEN;
                else if(k.equals("site")&&value.equals("unknown"))where+=" AND site=''";
                else{where+=" AND "+k+"=?";args.add(value);}
            }
            try{
                for(String k:Arrays.asList("from","to"))if(!f.getOrDefault(k,"").isEmpty()){
                    LocalDate d=LocalDate.parse(f.get(k));boolean start=k.equals("from");
                    where+=start?" AND created>=?":" AND created<?";args.add(AdminTime.epochStart(start?d:d.plusDays(1)));
                }
            }catch(DateTimeException e){throw bad();}
            Map<String,Object> out=new LinkedHashMap<>();
            out.put("summary",jdbc.queryForMap("SELECT COUNT(*) AS total,COALESCE(SUM(status IN "+OPEN+"),0) AS actionCount,"+
                "COALESCE(SUM(status IN ('under_review','warning_under_review','appeal_under_review')),0) AS pendingCount,"+
                "COALESCE(SUM(status='prevented'),0) AS preventedCount FROM nova_dispute_case d"+where,args.toArray()));
            args.add((page-1)*20);
            List<Map<String,Object>> rows=new ArrayList<>();
            for(Map<String,Object> row:jdbc.queryForList("SELECT * FROM nova_dispute_case d"+where+" ORDER BY created DESC,case_key DESC LIMIT 20 OFFSET ?",args.toArray()))
                rows.add(view(row,admin));
            out.put("items",rows);
            for(String k:Arrays.asList("status","brand","site","case_type","reason"))
                out.put(k,jdbc.queryForList("SELECT DISTINCT "+k+" FROM nova_dispute_case d"+visible+" AND "+k+"<>'' ORDER BY "+k,String.class,scopeArgs.toArray()));
            Map<String,Object> health=jdbc.queryForMap("SELECT MIN(last_success) AS synced,COUNT(*) AS profiles,COALESCE(SUM(problem<>''),0) AS problems FROM nova_dispute_sync");
            out.put("synced",health.get("synced"));out.put("syncing",sync.running());
            out.put("complete",sync.error().isEmpty()&&number(health.get("profiles"))>0&&number(health.get("problems"))==0);
            if(admin){
                out.put("syncError",sync.error());
                out.put("accounts",jdbc.queryForList("SELECT COALESCE(p.name,'原账户') AS name,s.last_success,s.problem,s.records_seen FROM nova_dispute_sync s LEFT JOIN nova_stripe_account_profile p ON p.id=CAST(s.profile_id AS BINARY) ORDER BY s.profile_id"));
            }
            return out;
        }
    }
    @Override public Map<String,Object> detail(String key,boolean admin){
        try(SiteWorkspaceContext.Scope unused=primary()){
            if(!sync.connected())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Case feed is not connected");
            if(!key.matches("[0-9a-f]{32}"))throw bad();
            List<Object> args=new ArrayList<>();
            String visible=visibleCases(admin,args);
            args.add(key);
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_dispute_case d"+visible+" AND case_key=?",args.toArray());
            if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Dispute not found");
            Map<String,Object> row=rows.get(0),result=view(row,admin);
            try{result.put("facts",json.readValue(str(row.get("facts")),Map.class));}
            catch(Exception e){throw new IllegalStateException("Dispute summary unavailable");}
            result.put("history",jdbc.queryForList("SELECT status,submissions,observed FROM nova_dispute_history WHERE case_key=? ORDER BY id",key));
            String site=str(row.get("site"));
            if(!site.isEmpty()&&SiteWorkspaceContext.sites().contains(site))
                try(SiteWorkspaceContext.Scope source=SiteWorkspaceContext.use(site)){result.put("service",fulfillment(row,admin));}
            return result;
        }
    }
    private Map<String,Object> fulfillment(Map<String,Object> row,boolean admin){
        String order=str(row.get("order_id"));
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT o.kind,o.charge_type,o.status,o.coins,o.bonus_coins,o.duration_hours,"+
            "TIMESTAMPDIFF(SECOND,'1970-01-01',o.paid_at) AS paid, TIMESTAMPDIFF(SECOND,'1970-01-01',i.period_end) AS period_end,"+
            "EXISTS(SELECT 1 FROM nova_account_activity a WHERE a.subject=o.subject AND a.event_name='PAYMENT' AND a.content_id=o.id) AS payment_recorded,"+
            "(SELECT SUM(delta) FROM nova_coin_ledger g WHERE g.subject=o.subject AND g.reference_id=o.id AND g.delta>0) AS credited "+
            "FROM nova_payment_order o LEFT JOIN nova_stripe_invoice i ON i.order_id=o.id WHERE o.id=? AND o.mode='stripe'"+
            (admin?"":" AND "+SubmittedCardPayment.activePurchase("o")),order);
        if(orders.isEmpty())return null;
        Map<String,Object> info=orders.get(0);
        long start=number(info.get("paid")),end=number(row.get("created"));
        if(start>0&&end>=start){
            if(number(info.get("period_end"))>start)end=Math.min(end,number(info.get("period_end")));
            end=Math.min(end,start+90L*86400);
            info.put("activityThrough",end);
            info.put("activity",jdbc.queryForMap("SELECT COUNT(*) AS sessions,COALESCE(SUM(w.watched_seconds),0) AS seconds,"+
                "TIMESTAMPDIFF(SECOND,'1970-01-01',MIN(w.started_at)) AS first_view,TIMESTAMPDIFF(SECOND,'1970-01-01',MAX(w.started_at)) AS last_view "+
                "FROM nova_watch_session w JOIN nova_payment_order o ON o.subject=w.subject AND o.id=? "+
                "WHERE w.started_at>=o.paid_at AND w.started_at<=? AND w.watched_seconds>0",order,LocalDateTime.ofEpochSecond(end,0,ZoneOffset.UTC)));
        }
        if (!admin) info.remove("period_end");
        return info;
    }
}
