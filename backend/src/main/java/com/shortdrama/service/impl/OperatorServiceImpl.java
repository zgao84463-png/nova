package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.OperatorService;
import com.shortdrama.service.StaffAccessService;
import com.shortdrama.service.OperatorPermissionService;
import com.shortdrama.service.TrafficService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.utils.AdminSearchFilters;
import static com.shortdrama.utils.TrafficValues.number;
import static com.shortdrama.utils.TrafficValues.flag;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service("operatorService")
public class OperatorServiceImpl implements OperatorService {
    private static final int SESSION_TIMEOUT_SECONDS=5*60*60;
    private final JdbcTemplate jdbc;
    private final TrafficService traffic;
    private final OperatorPermissionService permissions;
    private final StaffAccessService staff;
    private final String adminUsername;
    private final BCryptPasswordEncoder passwords=new BCryptPasswordEncoder();
    private final String dummyHash=passwords.encode(UUID.randomUUID().toString());
    public OperatorServiceImpl(JdbcTemplate jdbc,TrafficService traffic,OperatorPermissionService permissions,@Value("${app.admin-username:}") String adminUsername,StaffAccessService staff) {
        this.staff=staff;
        this.jdbc=jdbc;this.traffic=traffic;this.permissions=permissions;this.adminUsername=adminUsername;
    }
    private static void bad(String message){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private Map<String,Object> account(long id){List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_ad_operator WHERE id=?",id);if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"投手不存在");return rows.get(0);}
    /** 持久化失败计数，连续失败五次锁定十五分钟；不同请求间同一账户串行校验。 */
    @Override @Transactional
    public boolean login(String username,String password,HttpSession session) {
        if(username==null||password==null||username.length()>64||password.length()>72)return false;
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_ad_operator WHERE username=? FOR UPDATE",username);
        if(rows.isEmpty()){passwords.matches(password,dummyHash);return false;}
        Map<String,Object> row=rows.get(0);long id=((Number)row.get("id")).longValue();
        LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);
        Object locked=row.get("locked_until");
        LocalDateTime until=locked instanceof java.sql.Timestamp?((java.sql.Timestamp)locked).toLocalDateTime():(LocalDateTime)locked;
        if(!Boolean.TRUE.equals(row.get("enabled"))||(until!=null&&until.isAfter(now)))return false;
        if(!passwords.matches(password,row.get("password_hash").toString())) {
            int failed=until!=null?1:((Number)row.get("failed_attempts")).intValue()+1;
            jdbc.update("UPDATE nova_ad_operator SET failed_attempts=?,locked_until=? WHERE id=?",failed,failed>=5?now.plusMinutes(15):null,id);return false;
        }
        jdbc.update("UPDATE nova_ad_operator SET failed_attempts=0,locked_until=NULL,last_login=? WHERE id=?",now,id);
        session.removeAttribute("NOVA_ADMIN_AUTH");session.removeAttribute("NOVA_ADMIN_NAME");
        session.setAttribute("NOVA_OPERATOR_ID",id);session.setAttribute("NOVA_OPERATOR_VERSION",((Number)row.get("session_version")).longValue());
        session.setMaxInactiveInterval(SESSION_TIMEOUT_SECONDS);
        return true;
    }
    @Override public Map<String,Object> current(HttpSession session) {
        if(session==null||!(session.getAttribute("NOVA_OPERATOR_ID") instanceof Long))return null;
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,username,name,enabled,session_version FROM nova_ad_operator WHERE id=?",session.getAttribute("NOVA_OPERATOR_ID"));
        if(rows.isEmpty())return null;Map<String,Object> row=rows.get(0);
        if(!Boolean.TRUE.equals(row.get("enabled"))||!Objects.equals(session.getAttribute("NOVA_OPERATOR_VERSION"),((Number)row.get("session_version")).longValue()))return null;
        // 验证通过的旧会话也应用五小时闲置超时，不延长已停用或已吊销的会话。
        session.setMaxInactiveInterval(SESSION_TIMEOUT_SECONDS);
        row.remove("session_version");row.remove("enabled");return row;
    }
    @Override public long requireOperator(HttpSession session){Map<String,Object> user=current(session);if(user==null)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"投手会话已失效，请重新登录");return ((Number)user.get("id")).longValue();}
    @Override public Map<String,Object> list(Map<String,String> filters) {
        int page=AdminSearchFilters.integer(filters,"page",1),size=AdminSearchFilters.integer(filters,"size",20);if(page<1||page>100000||size<1||size>100)bad("分页参数无效");
        String q=AdminSearchFilters.text(filters,"q"),enabled=AdminSearchFilters.choice(filters,"enabled","yes","no");
        String where=" FROM nova_ad_operator o WHERE (o.username LIKE ? ESCAPE '!' OR o.name LIKE ? ESCAPE '!')";
        List<Object> args=new ArrayList<>(Arrays.asList(AdminSearchFilters.pattern(q),AdminSearchFilters.pattern(q)));
        if(!enabled.isEmpty()){where+=" AND o.enabled=?";args.add("yes".equals(enabled));}
        long total=jdbc.queryForObject("SELECT COUNT(*)"+where,Long.class,args.toArray());page=(int)Math.min(page,Math.max(1,(total+size-1)/size));
        args.add(size);args.add((page-1)*size);
        Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",size);
        out.put("items",AdminTime.utcRows(jdbc.queryForList("SELECT o.id,o.username,o.name,o.enabled,o.created_at,o.last_login,"+
            "(SELECT COUNT(*) FROM nova_ad_link l WHERE l.operator_id=o.id AND l.deleted=FALSE) AS linkCount,"+
            "(SELECT COUNT(*) FROM nova_ad_link l WHERE l.operator_id=o.id AND l.deleted=FALSE AND l.enabled=TRUE) AS activeLinkCount"+where+" ORDER BY o.id DESC LIMIT ? OFFSET ?",args.toArray()),"created_at","last_login"));return out;
    }
    @Override @Transactional public void save(Long id,Map<String,Object> value) {
        String username=String.valueOf(value.getOrDefault("username","")).trim(),name=String.valueOf(value.getOrDefault("name","")).trim(),password=String.valueOf(value.getOrDefault("password",""));
        if(!username.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{2,63}")||username.equalsIgnoreCase(adminUsername))bad("账号须为3至64位字母、数字或 _.@-，且不能与管理员相同");
        if(staff.reserved(username))bad("此登录账号已由员工使用");
        if(name.isEmpty()||name.length()>80)bad("请输入80字以内的投手名称");
        if((id==null||!password.isEmpty())&&(password.length()<10||password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72))bad("密码至少10位，且不超过72字节");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_operator WHERE username=? AND id<>?",Integer.class,username,id==null?0:id)>0)bad("投手账号已存在");
        boolean enabled=Boolean.TRUE.equals(value.get("enabled"));
        if(id==null){
            // 旧账号缺权限行时保留原工作台。新建账号必须在同一事务显式写入权限，避免沿用旧默认值。
            Object raw=value.get("permissions");
            if(!(raw instanceof List))bad("请刷新页面，先确认投手权限再创建账号");
            List<String> granted=new ArrayList<>();
            for(Object item:(List<?>)raw){
                if(!(item instanceof String))bad("权限项无效");
                granted.add((String)item);
            }
            jdbc.update("INSERT INTO nova_ad_operator(username,name,password_hash,enabled,created_at) VALUES (?,?,?,FALSE,?)",username,name,passwords.encode(password),LocalDateTime.now(ZoneOffset.UTC));
            long created=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            permissions.save(created,granted);
            if(enabled)jdbc.update("UPDATE nova_ad_operator SET enabled=TRUE WHERE id=?",created);
        }
        else {
            account(id);
            // 修改资料时保留数据库最新的启停状态。只有明确的启停操作才会提交 enabled。
            jdbc.update("UPDATE nova_ad_operator SET username=?,name=?,enabled=COALESCE(?,enabled),session_version=session_version+1 WHERE id=?",username,name,value.containsKey("enabled")?enabled:null,id);
            if(!password.isEmpty())jdbc.update("UPDATE nova_ad_operator SET password_hash=?,failed_attempts=0,locked_until=NULL WHERE id=?",passwords.encode(password),id);
            jdbc.update("UPDATE nova_ad_link SET operator_name=? WHERE operator_id=?",name,id);
        }
    }
    @Override public Map<String,Object> links(Long operatorId,Map<String,String> filters) {
        int page=AdminSearchFilters.integer(filters,"page",1),size=AdminSearchFilters.integer(filters,"size",20);if(page<1||page>100000||size<1||size>100)bad("分页参数无效");
        String q=AdminSearchFilters.pattern(AdminSearchFilters.text(filters,"q"));
        String where=" FROM nova_ad_link l WHERE l.deleted=FALSE AND (l.name LIKE ? ESCAPE '!' OR l.traffic_id LIKE ? ESCAPE '!')";
        List<Object> args=new ArrayList<>(Arrays.asList(q,q));
        if(operatorId!=null){where+=" AND l.operator_id=?";args.add(operatorId);}
        long total=jdbc.queryForObject("SELECT COUNT(*)"+where,Long.class,args.toArray());page=(int)Math.min(page,Math.max(1,(total+size-1)/size));args.add(size);args.add((page-1)*size);
        List<Map<String,Object>> items=jdbc.queryForList("SELECT l.id,l.name,l.traffic_id,l.platform,l.account,l.operator_id,l.operator_name,l.drama_id,l.episode,l.enabled,l.created_at"+where+" ORDER BY l.id DESC LIMIT ? OFFSET ?",args.toArray());
        for(Map<String,Object> item:items){item.put("url",traffic.landing(item));item.put("macros",traffic.macros(item.get("platform").toString()));}
        Map<String,Object> out=new LinkedHashMap<>();out.put("items",items);out.put("total",total);out.put("page",page);out.put("size",size);return out;
    }
    @Override @Transactional public void assign(long linkId,Long operatorId,Long expectedOperatorId){
        List<Long> owners=jdbc.queryForList("SELECT operator_id FROM nova_ad_link WHERE id=? AND deleted=FALSE FOR UPDATE",Long.class,linkId);
        if(owners.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"链接不存在或已删除");
        if(!Objects.equals(owners.get(0),expectedOperatorId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"链接归属已发生变化，请重新查询后确认");
        assign(linkId,operatorId);
    }
    @Override @Transactional public void assign(long linkId,Long operatorId){
        Map<String,Object> user=operatorId==null?null:account(operatorId);
        if(jdbc.update("UPDATE nova_ad_link SET operator_id=?,operator_name=? WHERE id=? AND deleted=FALSE",operatorId,user==null?"":user.get("name"),linkId)!=1)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"链接不存在或已删除");
    }
    /** 自建资源可管理，分配链接关联的共享资源只读；密钥始终不返回。 */
    @Override public Map<String,Object> trafficOptions(long operatorId){
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("products",jdbc.queryForList("SELECT p.id,p.name,p.enabled,(p.operator_id=? AND NOT EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.product_id=p.id AND l.deleted=FALSE AND (l.operator_id IS NULL OR l.operator_id<>?)) AND NOT EXISTS (SELECT 1 FROM nova_ad_pixel x WHERE x.product_id=p.id AND (x.operator_id IS NULL OR x.operator_id<>?))) AS canManage FROM nova_ad_product p WHERE p.operator_id=? OR EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.product_id=p.id AND l.operator_id=? AND l.deleted=FALSE) ORDER BY p.id DESC",operatorId,operatorId,operatorId,operatorId,operatorId));
        List<Map<String,Object>> pixels=jdbc.queryForList("SELECT p.id,p.product_id,p.name,p.platform,p.pixel_code,p.test_code,p.enabled,(LENGTH(p.secret)>0) AS hasSecret,(p.operator_id=? AND EXISTS (SELECT 1 FROM nova_ad_product pr WHERE pr.id=p.product_id AND pr.operator_id=? AND NOT EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.product_id=pr.id AND l.deleted=FALSE AND (l.operator_id IS NULL OR l.operator_id<>?)) AND NOT EXISTS (SELECT 1 FROM nova_ad_pixel x WHERE x.product_id=pr.id AND (x.operator_id IS NULL OR x.operator_id<>?)))) AS canManage FROM nova_ad_pixel p WHERE p.operator_id=? OR EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.operator_id=? AND l.deleted=FALSE AND l.product_id=p.product_id AND l.platform=p.platform AND (l.pixel_id=p.id OR l.pixel_id IS NULL)) ORDER BY p.id DESC",operatorId,operatorId,operatorId,operatorId,operatorId,operatorId);
        for(Map<String,Object> pixel:pixels)if(!flag(pixel.get("canManage")))pixel.remove("test_code");
        out.put("pixels",pixels);
        out.put("deliveryEnabled",traffic.deliveryEnabled());
        // 只提供推广选项，不返回片源、私有配置或观众数据。
        boolean shared=com.shortdrama.config.SharedCatalogContext.enabled();
        List<Map<String,Object>> dramas=jdbc.queryForList("SELECT d.id,d.title,d.en,"+
            (shared?"l.published FROM nova_drama d JOIN nova_catalog_local l ON l.id=d.id":"TRUE AS published FROM nova_drama d")+
            " WHERE EXISTS (SELECT 1 FROM nova_episode e WHERE e.drama_id=d.id AND e.video_url<>'') ORDER BY d.id DESC");
        Map<Integer,List<Integer>> numbers=new HashMap<>();
        jdbc.query("SELECT drama_id,number FROM nova_episode WHERE video_url<>'' ORDER BY drama_id,number",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> numbers.computeIfAbsent(rs.getInt(1),k->new ArrayList<>()).add(rs.getInt(2)));
        for(Map<String,Object> drama:dramas) {
            drama.put("published",flag(drama.get("published")));
            drama.put("episodeNumbers",numbers.getOrDefault(((Number)drama.get("id")).intValue(),Collections.emptyList()));
        }
        out.put("dramas",dramas);
        return out;
    }
    @Override public Map<String,Object> trafficLinks(long operatorId,Map<String,String> filters){
        Map<String,String> scoped=new HashMap<>(filters);scoped.put("operatorId",String.valueOf(operatorId));scoped.put("initialPaymentsOnly","true");
        return traffic.linksPage(scoped);
    }
    private String resourceTable(String resource){
        switch(resource){case "links":return "nova_ad_link";case "products":return "nova_ad_product";case "pixels":return "nova_ad_pixel";default:throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"资源类型无效");}
    }
    private void forbidden(){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能管理自己名下的独立配置，共享配置请联系管理员");}
    private Map<String,Object> owned(long operatorId,String table,long id){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM "+table+" WHERE id=? AND operator_id=?"+("nova_ad_link".equals(table)?" AND deleted=FALSE":"")+" FOR UPDATE",id,operatorId);
        if(rows.isEmpty())forbidden();return rows.get(0);
    }
    /** 锁定关联记录，避免检查后管理员重新分配链接造成越权修改共享配置。 */
    private void independentProduct(long operatorId,long product){
        owned(operatorId,"nova_ad_product",product);
        for(Map<String,Object> row:jdbc.queryForList("SELECT operator_id FROM nova_ad_link WHERE product_id=? AND deleted=FALSE FOR UPDATE",product))if(number(row.get("operator_id"))!=operatorId)forbidden();
        for(Map<String,Object> row:jdbc.queryForList("SELECT operator_id FROM nova_ad_pixel WHERE product_id=? FOR UPDATE",product))if(number(row.get("operator_id"))!=operatorId)forbidden();
    }
    private void readableProduct(long operatorId,long product){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT operator_id FROM nova_ad_product WHERE id=? FOR UPDATE",product);
        if(rows.isEmpty())forbidden();
        if(number(rows.get(0).get("operator_id"))!=operatorId&&jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link WHERE product_id=? AND operator_id=? AND deleted=FALSE",Integer.class,product,operatorId)==0)forbidden();
    }
    private void readablePixel(long operatorId,long pixel){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_pixel p WHERE p.id=? AND (p.operator_id=? OR EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.operator_id=? AND l.deleted=FALSE AND l.product_id=p.product_id AND l.platform=p.platform AND (l.pixel_id=p.id OR l.pixel_id IS NULL)))",Integer.class,pixel,operatorId,operatorId)==0)forbidden();
    }
    @Override @Transactional public Map<String,Object> saveTrafficResource(long operatorId,String resource,Long id,Map<String,Object> value){
        String table=resourceTable(resource);Map<String,Object> old=id==null?null:owned(operatorId,table,id);
        Map<String,Object> safe=new HashMap<>(value);
        // 所有权只取会话，客户端不得转移或冒用其他投手。
        safe.put("operatorId",operatorId);
        if("links".equals(resource)){
            readableProduct(operatorId,number(safe.get("productId")));
            long pixel=number(safe.get("pixelId"));if(pixel>0)readablePixel(operatorId,pixel);
            return traffic.saveLink(id,safe,operatorId);
        }else if("products".equals(resource)){
            if(id!=null)independentProduct(operatorId,id);
            traffic.saveProduct(id,safe);
        }else{
            if(old!=null)independentProduct(operatorId,number(old.get("product_id")));
            independentProduct(operatorId,number(safe.get("productId")));
            traffic.savePixel(id,safe);
        }
        if(id==null){
            long created=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            jdbc.update("UPDATE "+table+" SET operator_id=? WHERE id=?",operatorId,created);
        }
        return null;
    }
    @Override @Transactional public void deleteTrafficResource(long operatorId,String resource,long id){
        Map<String,Object> old=owned(operatorId,resourceTable(resource),id);
        if("links".equals(resource))traffic.deleteLink(id);
        else if("products".equals(resource)){independentProduct(operatorId,id);traffic.deleteProduct(id);}
        else{independentProduct(operatorId,number(old.get("product_id")));traffic.deletePixel(id);}
    }
    @Override public Map<String,Object> testTrafficPixel(long operatorId,long id){
        return traffic.testPixel(id,operatorId);
    }
    @Override public Map<String,Object> options(long operatorId){
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("links",jdbc.queryForList("SELECT id,name,traffic_id,operator_name,platform,account,deleted FROM nova_ad_link WHERE operator_id=? ORDER BY id DESC",operatorId));
        out.put("operators",jdbc.queryForList("SELECT name FROM nova_ad_operator WHERE id=?",operatorId));
        out.put("accounts",jdbc.queryForList("SELECT DISTINCT COALESCE(NULLIF(account,''),'未设置') AS name FROM nova_ad_link WHERE operator_id=? ORDER BY name",operatorId));
        out.put("currencies",jdbc.queryForList("SELECT DISTINCT o.currency FROM nova_payment_order o" + ManualAttributionServiceImpl.ORDER_JOINS + " WHERE l.operator_id=? AND "+RevenueAccess.ACTIVE_ONLY.orderCondition("o"),operatorId));
        out.put("dramas",jdbc.queryForList("SELECT DISTINCT d.id,d.title,d.title AS name FROM nova_ad_link l JOIN nova_drama d ON d.id=l.drama_id WHERE l.operator_id=?",operatorId));out.put("products",Collections.emptyList());return out;
    }
}
