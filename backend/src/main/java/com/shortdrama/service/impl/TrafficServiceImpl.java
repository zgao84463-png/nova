package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.AdminSearchFilters;
import com.shortdrama.utils.MetaBotTraffic;
import com.shortdrama.config.SiteWorkspaceContext;

import com.shortdrama.service.*;
import static com.shortdrama.utils.TrafficValues.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.BillingProperties;
import java.time.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** 投流管理与归因：注册使用首次触点，订单冻结最近 30 天触点；回传采用事务内持久化 outbox。 */
@Service("trafficService")
public class TrafficServiceImpl implements TrafficService {
    @org.springframework.beans.factory.annotation.Autowired private PlaybackQualityService quality;
    private final JdbcTemplate jdbc; private final ObjectMapper json; private final CatalogService catalog; private final String frontend;
    private final BillingProperties billing;
    private final FirstConversionService firstConversion;
    private final MarketingAnalyticsService marketing;
    private final ConversionSender conversionSender;
    private final SystemLogService logs;
    @Value("${app.traffic.delivery-enabled:true}") private boolean deliveryEnabled;
    @Value("${app.traffic.queue-enabled:true}") private boolean queueEnabled;
    
    public TrafficServiceImpl(JdbcTemplate jdbc,ObjectMapper json,CatalogService catalog,@Value("${app.frontend-url}") String frontend,BillingProperties billing,FirstConversionService firstConversion,MarketingAnalyticsService marketing,ConversionSender conversionSender,SystemLogService logs) { this.jdbc=jdbc;this.json=json;this.catalog=catalog;this.frontend=frontend;this.billing=billing;this.firstConversion=firstConversion;this.marketing=marketing;this.conversionSender=conversionSender;this.logs=logs; }
    
    
    
    
    
    
    
    
    private Map<String,Object> row(String table,long id) { List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM "+table+" WHERE id=?",id);if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"记录不存在");return rows.get(0); }
    @Override
    public Map<String,Object> options() {
        Map<String,Object> result=new LinkedHashMap<>();result.put("deliveryEnabled",deliveryEnabled());result.put("mockConversionsEnabled",billing.isMockConversionsEnabled());result.put("products",jdbc.queryForList("SELECT * FROM nova_ad_product ORDER BY id DESC"));
        result.put("pixels",jdbc.queryForList("SELECT id,product_id,name,platform,pixel_code,test_code,enabled,(LENGTH(secret)>0) AS hasSecret FROM nova_ad_pixel ORDER BY id DESC"));
        result.put("operators",jdbc.queryForList("SELECT id,username,name,enabled FROM nova_ad_operator ORDER BY name,id"));return result;
    }
    @Override
    @Transactional public void saveProduct(Long id,Map<String,Object> value) {
        String name=required(value.get("name"),80);boolean enabled=flag(value.get("enabled"));
        if(id==null) jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,?)",name,enabled);
        else { row("nova_ad_product",id);jdbc.update("UPDATE nova_ad_product SET name=?,enabled=? WHERE id=?",name,enabled,id); }
    }
    /** 密钥只允许写入；编辑留空保留原值，列表和日志永不返回密钥。 */
    @Override
    @Transactional public void savePixel(Long id,Map<String,Object> value) {
        long product=number(value.get("productId"));row("nova_ad_product",product);
        String name=required(value.get("name"),80),p=platform(value.get("platform")),code=required(value.get("pixelCode"),100),secret=text(value.get("secret"),4000),test=text(value.get("testCode"),100);
        if(secret.contains("\r")||secret.contains("\n"))bad("回传密钥不能包含换行符");
        if(!code.matches(p.equals("facebook")?"[0-9]{5,40}":p.equals("google")?"G-[A-Z0-9]{4,40}":"[A-Za-z0-9_-]{5,100}")) bad("像素 ID 格式无效");
        if(!test.matches("[A-Za-z0-9_-]{0,100}")) bad("测试代码格式无效");
        boolean enabled=flag(value.get("enabled"));
        Map<String,Object> old=id==null?null:row("nova_ad_pixel",id);
        if(old!=null&&(!p.equals(old.get("platform"))||!code.equals(old.get("pixel_code"))||product!=number(old.get("product_id"))))jdbc.update("UPDATE nova_ad_delivery SET status='SKIPPED',message='像素目标配置已变更' WHERE pixel_id=? AND status IN ('PENDING','RETRY','READY','SENDING')",id);
        if(old!=null && secret.isEmpty()) { if(!p.equals(old.get("platform"))||!code.equals(old.get("pixel_code"))) bad("更换平台或像素 ID 时请填写对应新密钥");secret=old.get("secret").toString(); }
        if(enabled && secret.isEmpty()) bad("启用回传前请填写密钥");
        if(id==null) jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret,test_code,enabled) VALUES (?,?,?,?,?,?,?)",product,name,p,code,secret,test,enabled);
        else jdbc.update("UPDATE nova_ad_pixel SET product_id=?,name=?,platform=?,pixel_code=?,secret=?,test_code=?,enabled=? WHERE id=?",product,name,p,code,secret,test,enabled,id);
    }
    @Override public Map<String,Object> testPixel(long id,Long operatorId) {
        Map<String,Object> pixel;
        if(operatorId==null){
            pixel=row("nova_ad_pixel",id);
        }else{
            List<Map<String,Object>> rows=jdbc.queryForList(
                "SELECT p.platform,p.pixel_code,p.secret,p.test_code FROM nova_ad_pixel p "+
                "JOIN nova_ad_product pr ON pr.id=p.product_id WHERE p.id=? AND p.operator_id=? AND pr.operator_id=? "+
                "AND NOT EXISTS (SELECT 1 FROM nova_ad_link l WHERE l.product_id=pr.id AND l.deleted=FALSE AND (l.operator_id IS NULL OR l.operator_id<>?)) "+
                "AND NOT EXISTS (SELECT 1 FROM nova_ad_pixel x WHERE x.product_id=pr.id AND (x.operator_id IS NULL OR x.operator_id<>?))",
                id,operatorId,operatorId,operatorId,operatorId);
            if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"无权测试该像素");
            pixel=rows.get(0);
        }
        return conversionSender.checkPixel(pixel,com.shortdrama.utils.FrontendOrigins.current(frontend));
    }
    @Override
    @Transactional public void deleteProduct(long id) { if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link WHERE product_id=? AND deleted=FALSE",Integer.class,id)>0 || jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_pixel WHERE product_id=?",Integer.class,id)>0) bad("请先移除产品下的投流链接及像素");jdbc.update("DELETE FROM nova_ad_product WHERE id=?",id); }
    @Override
    @Transactional public void deletePixel(long id) { if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link WHERE pixel_id=? AND deleted=FALSE",Integer.class,id)>0) bad("像素仍被投流链接指定使用");jdbc.update("UPDATE nova_ad_delivery SET status='SKIPPED',message='像素已删除' WHERE pixel_id=? AND status IN ('PENDING','RETRY','READY','SENDING')",id);jdbc.update("DELETE FROM nova_ad_pixel WHERE id=?",id); }
    @Override public boolean deliveryEnabled(){return deliveryEnabled&&queueEnabled;}

    @Override @Transactional
    public Map<String,Object> saveLink(Long id,Map<String,Object> value){
        return saveLink(id,value,null);
    }

    // 请求标识按站点、操作人隔离，复用现有唯一键。旧客户端没有标识时仍分配随机 ID。
    private String newTrafficId(Object requestKey,Long actingOperator){
        if(requestKey==null)return "t"+uuid();
        String key=required(requestKey,64);
        if(!key.matches("[a-zA-Z0-9-]{16,64}"))bad("建链请求标识无效");
        String scope=SiteWorkspaceContext.current()+":"+(actingOperator==null?"admin":actingOperator)+":"+key;
        return "t"+UUID.nameUUIDFromBytes(scope.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
    }

    @Override @Transactional
    public Map<String,Object> saveLink(Long id,Map<String,Object> value,Long actingOperator) {
        String name=required(value.get("name"),100),p=platform(value.get("platform"));
        long product=number(value.get("productId")),drama=number(value.get("dramaId")),episode=number(value.get("episode")),pixel=number(value.get("pixelId"));
        row("nova_ad_product",product);
        if(drama<1||drama>Integer.MAX_VALUE||episode<1||episode>10000||pixel<0)bad("推广短剧、集数或像素无效");
        catalog.validateEpisode((int)drama,(int)episode);
        if(pixel>0) {
            Map<String,Object> px=row("nova_ad_pixel",pixel);
            if(number(px.get("product_id"))!=product||!p.equals(px.get("platform")))bad("像素须属于当前产品及平台");
        }
        long oldOwner=0;
        if(id!=null){
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT operator_id,drama_id,episode,platform FROM nova_ad_link WHERE id=? AND deleted=FALSE FOR UPDATE",id);
            if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"链接不存在或已删除");
            Map<String,Object> old=rows.get(0);
            oldOwner=number(old.get("operator_id"));
            if(actingOperator!=null&&oldOwner!=actingOperator)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"链接已改派");
            if(value.containsKey("expectedOperatorId")&&number(value.get("expectedOperatorId"))!=oldOwner)
                throw new ResponseStatusException(HttpStatus.CONFLICT,"链接归属已变化，请刷新后重试");
            if(drama!=number(old.get("drama_id"))||episode!=number(old.get("episode"))||!p.equals(old.get("platform")))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"请保留原链接，另建链接后替换广告网址");
        }
        long operator=actingOperator!=null?actingOperator:value.containsKey("operatorId")?number(value.get("operatorId")):oldOwner;
        if(operator<0)bad("投手编号无效");
        // 旧管理页在暂停或编辑时也提交打开页面时的投手，不能覆盖另一窗口已确认的归属。
        if(id!=null && operator!=oldOwner && !value.containsKey("expectedOperatorId"))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"请刷新链接列表，重新确认改派前的归属");
        String operatorName=operator>0?row("nova_ad_operator",operator).get("name").toString():text(value.get("operator"),80);
        String account=text(value.get("account"),100),remark=text(value.get("remark"),500);
        boolean enabled=flag(value.get("enabled"));
        if(id!=null){
            jdbc.update("UPDATE nova_ad_link SET name=?,account=?,operator_name=?,product_id=?,pixel_id=?,remark=?,enabled=?,operator_id=? WHERE id=?",
                name,account,operatorName,product,pixel==0?null:pixel,remark,enabled,operator==0?null:operator,id);
            return null;
        }
        String trafficId=newTrafficId(value.get("requestKey"),actingOperator);
        jdbc.update("INSERT INTO nova_ad_link(name,platform,account,operator_name,product_id,pixel_id,drama_id,episode,remark,enabled,operator_id,traffic_id,created_at) "+
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",
            name,p,account,operatorName,product,pixel==0?null:pixel,drama,episode,remark,enabled,operator==0?null:operator,trafficId,now());
        // 当前读可看到并发创建的结果。标识复用不能覆盖、复活或泄露改派后的链接。
        Map<String,Object> saved=jdbc.queryForMap("SELECT id,name,platform,account,operator_name,product_id,pixel_id,drama_id,episode,remark,enabled,operator_id,traffic_id,deleted "+
            "FROM nova_ad_link WHERE traffic_id=? FOR UPDATE",trafficId);
        if(flag(saved.get("deleted"))||operator!=number(saved.get("operator_id"))||!name.equals(saved.get("name"))||
            !p.equals(saved.get("platform"))||!account.equals(saved.get("account"))||!operatorName.equals(saved.get("operator_name"))||
            product!=number(saved.get("product_id"))||pixel!=number(saved.get("pixel_id"))||drama!=number(saved.get("drama_id"))||
            episode!=number(saved.get("episode"))||!remark.equals(saved.get("remark"))||enabled!=flag(saved.get("enabled")))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"本次请求已创建过链接，内容或归属有变化，请先查询原链接");
        saved.put("landingUrl",landing(saved));
        saved.put("urlParameters",macros(p));
        return saved;
    }
    /** 软删除保留统计及订单归因；暂停或删除链接会同时停止未发送回传。 */
    @Override
    public void deleteLink(long id) { jdbc.update("UPDATE nova_ad_link SET deleted=TRUE,enabled=FALSE WHERE id=?",id); }
    /** 可直接访问的落地页地址；平台占位符单独返回，供广告后台的 URL 参数栏使用。 */
    @Override
    public String landing(Map<String,Object> link) {
        return (com.shortdrama.config.SiteWorkspaceContext.primary()?frontend:"https://"+com.shortdrama.config.SiteWorkspaceContext.current())+"/?traffic_id="+link.get("traffic_id")+"&drama="+link.get("drama_id")+"&episode="+link.get("episode")+"&utm_source="+link.get("platform");
    }
    @Override
    public String macros(String p) { return p.equals("facebook")?"campaign_id={{campaign.id}}&campaign_name={{campaign.name}}&adset_id={{adset.id}}&adset_name={{adset.name}}&ad_id={{ad.id}}&ad_name={{ad.name}}":p.equals("google")?"campaign_id={campaignid}&adset_id={adgroupid}&ad_id={creative}":""; }
    /** 查询有界日期、平台及名称筛选；业务金额来自订单快照，联调开关控制模拟成交是否计入，始终保留模拟明细。 */
    @Override
    public List<Map<String,Object>> links(String from,String to,String p,String q) { return linkRows(from,to,p,q,500,0); }
    /** 管理链接分页，不再将最新 500 条伪装成完整列表。 */
    @Override
    public Map<String,Object> linksPage(String from,String to,String p,String q,int page,int size) {
        Pagination.validate(page,size);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link WHERE deleted=FALSE AND (?='' OR platform=?) AND (name LIKE ? OR traffic_id LIKE ?)",Long.class,p,p,"%"+q+"%","%"+q+"%");
        int current=Pagination.current(page,size,total);
        Map<String,Object> result=new LinkedHashMap<>();result.put("items",linkRows(from,to,p,q,size,(current-1)*size));result.put("total",total);result.put("page",current);result.put("size",size);return result;
    }
    @Override
    public Map<String,Object> linksPage(Map<String,String> values) {
        int page=AdminSearchFilters.integer(values,"page",1),size=AdminSearchFilters.integer(values,"size",20);Pagination.validate(page,size);
        String p=AdminSearchFilters.choice(values,"platform","facebook","tiktok","google"),q=AdminSearchFilters.text(values,"q");text(q,100);
        StringBuilder where=new StringBuilder();List<Object> args=new ArrayList<>();
        String linkId=AdminSearchFilters.text(values,"linkId");
        if(!linkId.isEmpty()){
            if(!linkId.matches("[1-9][0-9]{0,18}"))bad("链接编号无效");
            where.append(" AND l.id=?");args.add(linkId);
        }
        if(values.containsKey("operatorId")) {
            long operatorId=number(values.get("operatorId"));if(operatorId<1)bad("投手编号无效");
            where.append(" AND l.operator_id=?");args.add(operatorId);
        }
        for(String[] field:new String[][]{{"operator","operator_name"},{"account","account"}}){String v=AdminSearchFilters.text(values,field[0]);if(!v.isEmpty()){where.append(" AND l."+field[1]+" LIKE ? ESCAPE '!'");args.add(AdminSearchFilters.pattern(v));}}
        for(String[] field:new String[][]{{"productId","product_id"},{"dramaId","drama_id"},{"pixelId","pixel_id"}}){int v=AdminSearchFilters.integer(values,field[0],0);if(v<0)AdminSearchFilters.bad("编号无效");if(v>0){where.append(" AND l."+field[1]+"=?");args.add(v);}}
        String enabled=AdminSearchFilters.choice(values,"enabled","yes","no");if(!enabled.isEmpty()){where.append(" AND l.enabled=?");args.add("yes".equals(enabled));}
        List<Object> countArgs=new ArrayList<>(Arrays.asList(p,p,"%"+q+"%","%"+q+"%"));countArgs.addAll(args);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link l WHERE l.deleted=FALSE AND (?='' OR l.platform=?) AND (l.name LIKE ? OR l.traffic_id LIKE ?)"+where,Long.class,countArgs.toArray());page=Pagination.current(page,size,total);
        String from=values.getOrDefault("from",AdminTime.today().minusDays(29).toString()),to=values.getOrDefault("to",AdminTime.today().toString());
        Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",size);out.put("items",linkRows(from,to,p,q,size,(page-1)*size,where.toString(),args,"true".equals(values.get("initialPaymentsOnly")),values.getOrDefault("currency","USD").toUpperCase(Locale.ROOT),values));return out;
    }
    private List<Map<String,Object>> linkRows(String from,String to,String p,String q,int size,int offset) {return linkRows(from,to,p,q,size,offset,"",Collections.emptyList());}
    private List<Map<String,Object>> linkRows(String from,String to,String p,String q,int size,int offset,String extra,List<Object> extraArgs) {return linkRows(from,to,p,q,size,offset,extra,extraArgs,false,"USD",Collections.emptyMap());}
    private List<Map<String,Object>> linkRows(String from,String to,String p,String q,int size,int offset,String extra,List<Object> extraArgs,boolean initialOnly,String currency,Map<String,String> filters) {
        if(!currency.matches("[A-Z]{3}"))bad("请指定单一币种");
        LocalDate start,end;try{start=LocalDate.parse(from);end=LocalDate.parse(to).plusDays(1);}catch(Exception e){bad("日期格式无效");return null;}
        if(!end.isAfter(start)||end.isAfter(start.plusDays(367))) bad("日期范围最多 366 天");if(!p.isEmpty()) platform(p);text(q,100);
        LocalDateTime a=AdminTime.utcStart(start),b=AdminTime.utcStart(end);
        if(filters.containsKey("windowEnd")){
            String epoch=filters.get("windowEnd"),minutes=filters.getOrDefault("minutes","");
            if(filters.getOrDefault("linkId","").isEmpty() || !epoch.matches("[0-9]{1,10}") ||
               !Arrays.asList("15","60","1440","10080").contains(minutes))bad("监控时间窗无效");
            b=LocalDateTime.ofEpochSecond(Long.parseLong(epoch),0,ZoneOffset.UTC);
            a=b.minusMinutes(Integer.parseInt(minutes));
            if(a.isBefore(AdminTime.utcStart(start)) || b.isAfter(AdminTime.utcStart(end)))bad("监控时间窗与日期不符");
        }
        List<Object> linkArgs=new ArrayList<>(Arrays.asList(p,p,"%"+q+"%","%"+q+"%"));linkArgs.addAll(extraArgs);linkArgs.add(size);linkArgs.add(offset);
        List<Map<String,Object>> links=jdbc.queryForList("SELECT l.*,p.name AS product_name FROM nova_ad_link l LEFT JOIN nova_ad_product p ON p.id=l.product_id WHERE l.deleted=FALSE AND (?='' OR l.platform=?) AND (l.name LIKE ? OR l.traffic_id LIKE ?)"+extra+" ORDER BY l.id DESC LIMIT ? OFFSET ?",linkArgs.toArray());
        Map<Long,Map<String,Object>> visits=index(jdbc.queryForList("SELECT link_id,COUNT(*) AS visits,COUNT(DISTINCT visitor_id) AS visitors FROM nova_ad_visit WHERE created_at>=? AND created_at<? GROUP BY link_id",a,b));
        Map<Long,Map<String,Object>> events=index(jdbc.queryForList("SELECT link_id,SUM(event_name='ViewContent') AS views,SUM(event_name='PaywallView') AS paywallViews,SUM(event_name='PaywallView' AND content_id LIKE 'COINS%') AS coinPaywalls,SUM(event_name='PaywallView' AND content_id LIKE 'TIME%') AS timePaywalls FROM nova_ad_event e WHERE created_at>=? AND created_at<?"+
            TrafficAnalyticsServiceImpl.visibleEvents(initialOnly)+" GROUP BY link_id",a,b));
        Map<Long,Map<String,Object>> registrations=index(jdbc.queryForList(
            "SELECT l.id link_id,COUNT(*) registrations"+RegistrationSql.FORMAL_LINKS+" GROUP BY l.id",
            a.toEpochSecond(ZoneOffset.UTC),b.toEpochSecond(ZoneOffset.UTC)));
        String source=" FROM nova_payment_order o"+ManualAttributionServiceImpl.ORDER_JOINS+
            " WHERE l.id IS NOT NULL AND o.currency=? "+(initialOnly?" AND "+RevenueAccess.ACTIVE_ONLY.orderCondition("o")+
                " AND o.mode NOT IN ('mock','stripe_test')":"");
        Map<Long,Map<String,Object>> orders=index(jdbc.queryForList(
            "SELECT l.id link_id,COUNT(*) orders,COUNT(DISTINCT o.subject) checkoutUsers"+source+
            " AND o.created_at>=? AND o.created_at<? AND "+SubmittedCardPayment.statisticalOrder(initialOnly)+" GROUP BY l.id",currency,a,b));
        // Preserve the explicit admin-only simulated delivery mode. Operator views always require live money.
        String real=!initialOnly && billing.isMockConversionsEnabled()?"o.mode<>'stripe_test'":"o.mode NOT IN ('mock','stripe_test')";
        Map<Long,Map<String,Object>> receipts=index(jdbc.queryForList(
            "SELECT l.id link_id,SUM("+real+") paidOrders,COUNT(DISTINCT CASE WHEN "+real+" THEN o.subject END) paidUsers,"+
            "SUM(IF("+real+",o.price_minor,0)) revenueMinor,SUM(NOT ("+real+")) mockOrders,"+
            "SUM(IF("+real+",0,o.price_minor)) mockRevenueMinor"+source+
            " AND "+SubmittedCardPayment.SETTLED+" AND o.paid_at>=? AND o.paid_at<? GROUP BY l.id",currency,a,b));
        for(Map<String,Object> l:links) { long id=number(l.get("id"));l.putAll(visits.getOrDefault(id,Collections.emptyMap()));l.putAll(events.getOrDefault(id,Collections.emptyMap()));l.putAll(registrations.getOrDefault(id,Collections.emptyMap()));l.putAll(orders.getOrDefault(id,Collections.emptyMap()));l.putAll(receipts.getOrDefault(id,Collections.emptyMap()));for(String key:Arrays.asList("visits","visitors","registrations","views","paywallViews","coinPaywalls","timePaywalls","orders","checkoutUsers","paidOrders","paidUsers","revenueMinor","mockOrders","mockRevenueMinor"))l.putIfAbsent(key,0);l.put("conversionRate",number(l.get("visitors"))==0?0:(double)number(l.get("paidUsers"))*100/number(l.get("visitors")));l.put("landingUrl",landing(l));l.put("urlParameters",macros(l.get("platform").toString())); }
        return AdminTime.utcRows(links,"created_at");
    }
    private Map<Long,Map<String,Object>> index(List<Map<String,Object>> rows) { Map<Long,Map<String,Object>> m=new HashMap<>();for(Map<String,Object> r:rows)m.put(number(r.get("link_id")),r);return m; }
    private String encode(Map<String,Object> value) {try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("归因数据序列化失败");} }
    @Override
    public Map<String,Object> decode(String value) {try{return json.readValue(value,new TypeReference<Map<String,Object>>(){});}catch(Exception e){return new HashMap<>();} }
    /** 访客标识只能由服务器生成，保存在 HttpOnly Cookie 和 OAuth 使用的同一会话中。 */
    @Override
    public String visitor(HttpServletRequest request) {
        if(request==null)return null;
        if(request.getCookies()!=null)for(Cookie c:request.getCookies())if(COOKIE.equals(c.getName())&&c.getValue().matches("[a-f0-9]{32}"))return c.getValue();
        HttpSession session=request.getSession(false);return session==null?null:(String)session.getAttribute(COOKIE);
    }
    private HttpServletRequest request() { RequestAttributes attrs=RequestContextHolder.getRequestAttributes();return attrs instanceof ServletRequestAttributes?((ServletRequestAttributes)attrs).getRequest():null; }
    private Map<String,Object> visitRow(String id) { List<Map<String,Object>> rows=jdbc.queryForList("SELECT v.* FROM nova_ad_visit v JOIN nova_ad_visitor u ON u.id=v.visitor_id JOIN nova_ad_link l ON l.id=v.link_id WHERE v.id=? AND u.consent=TRUE AND l.enabled=TRUE AND l.deleted=FALSE AND v.created_at>=?",id,now().minusDays(7));return rows.isEmpty()?null:rows.get(0); }
    private Map<String,Object> currentVisit() { String v=visitor(request());if(v==null)return null;List<String> ids=jdbc.queryForList("SELECT last_visit FROM nova_ad_visitor WHERE id=? AND consent=TRUE",String.class,v);return ids.isEmpty()?null:visitRow(ids.get(0)); }
    // Compare server timestamps, so an older browser cookie cannot displace a newer account click.
    private Map<String,Object> activeTouch(String subject) {
        HttpServletRequest req=request();
        if(req!=null && req.getSession(false)!=null && Boolean.TRUE.equals(req.getSession(false).getAttribute("NOVA_AD_DENIED")))return null;
        List<Map<String,Object>> rows=jdbc.queryForList(
            "SELECT v.* FROM (SELECT last_visit FROM nova_ad_user WHERE subject=? UNION "+
            "SELECT last_visit FROM nova_ad_visitor WHERE id=?) clicks JOIN nova_ad_visit v ON v.id=clicks.last_visit "+
            "JOIN nova_ad_visitor u ON u.id=v.visitor_id AND u.consent=TRUE "+
            "JOIN nova_ad_link l ON l.id=v.link_id AND l.enabled=TRUE AND l.deleted=FALSE "+
            "WHERE v.created_at>=? "+
            "ORDER BY v.created_at DESC,(u.id=?) DESC LIMIT 1",subject,visitor(req),now().minusDays(7),visitor(req));
        return rows.isEmpty()?null:rows.get(0);
    }
    /** 页面浏览只接收白名单广告参数，源地址由本站域名拼接，不保存 OAuth code 或任意 URL。 */
    @Override
    @Transactional public Map<String,Object> visit(HttpServletRequest request,HttpServletResponse response,Map<String,Object> value) {
        // Meta 爬虫（真爬虫/网段表不可用时的自称爬虫）页面照常返回，但不建访客、不计访问、不产生 PageView 回传。
        if(MetaBotTraffic.excluded(request))return Collections.singletonMap("attributed",false);
        // 默认创建访问归因；旧客户端明确传 false 时仍拒绝该次归因请求。
        if(value.containsKey("consent")&&!flag(value.get("consent"))) bad("广告统计未启用");
        HttpSession session=request.getSession();rate(session);
        String visitor=visitor(request);if(visitor==null||jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_visitor WHERE id=?",Integer.class,visitor)==0) visitor=uuid();
        String traffic=text(value.get("trafficId"),40);Map<String,Object> previous=currentVisit();
        List<Map<String,Object>> links=jdbc.queryForList("SELECT * FROM nova_ad_link WHERE traffic_id=? AND enabled=TRUE AND deleted=FALSE",traffic);
        if(links.isEmpty() && traffic.isEmpty() && previous!=null) links=jdbc.queryForList("SELECT * FROM nova_ad_link WHERE id=? AND enabled=TRUE AND deleted=FALSE",previous.get("link_id"));
        if(links.isEmpty())return Collections.singletonMap("attributed",false);
        Map<String,Object> link=links.get(0);Map<String,Object> params=new LinkedHashMap<>();
        Object raw=value.get("params");if(raw instanceof Map) { Map<?,?> incoming=(Map<?,?>)raw;for(String k:Arrays.asList("campaign_id","campaign_name","adset_id","adset_name","ad_id","ad_name","utm_source","utm_medium","utm_campaign","utm_content","utm_term","fbclid","ttclid","gclid","fbp","fbc")){String s=text(incoming.get(k),250);if(!s.isEmpty()&&!s.contains("{{")&&!s.matches("\\{[a-z]+}"))params.put(k,s);} }
        if(traffic.isEmpty()&&previous!=null&&params.isEmpty())params=decode(previous.get("params").toString());
        String visit=uuid();String source=(com.shortdrama.config.SiteWorkspaceContext.primary()?frontend:"https://"+com.shortdrama.config.SiteWorkspaceContext.current())+"/?drama="+link.get("drama_id")+"&episode="+link.get("episode");
        String ip=text(request.getRemoteAddr(),80),ua=Objects.toString(request.getHeader("User-Agent"),"");if(ua.length()>512)ua=ua.substring(0,512);
        // An organic return gets its own page event but must not restart the seven-day click window.
        if(!traffic.isEmpty())jdbc.update("INSERT INTO nova_ad_visitor(id,first_visit,last_visit,consent,updated_at) VALUES (?,?,?,TRUE,?) ON DUPLICATE KEY UPDATE first_visit=COALESCE(first_visit,VALUES(first_visit)),last_visit=VALUES(last_visit),consent=TRUE,updated_at=VALUES(updated_at)",visitor,visit,visit,now());
        String country=com.shortdrama.utils.TrafficCountry.fromRequest(request);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at,country_code) VALUES (?,?,?,?,?,?,?,?,?)",visit,visitor,link.get("id"),encode(params),source,ip,ua,now(),country);
        if(!traffic.isEmpty())response.addHeader("Set-Cookie",COOKIE+"="+visitor+"; Path=/; Max-Age=604800; HttpOnly; SameSite=Lax"+(request.isSecure()?"; Secure":""));
        session.setAttribute(COOKIE,visitor);session.setAttribute("NOVA_AD_CURRENT_VISIT",visit);session.setAttribute("NOVA_AD_DENIED",Boolean.FALSE);
        String event=event(visit,"PageView","page2:"+visit,"","",0,"USD","live","");Map<String,Object> result=new LinkedHashMap<>();result.put("attributed",true);result.put("eventId",event);
        boolean monitored=!traffic.isEmpty() && Boolean.TRUE.equals(value.get("quality"))
            && Objects.toString(link.get("drama_id")).equals(Objects.toString(value.get("landingDrama")))
            && "1".equals(Objects.toString(link.get("episode")));
        if (monitored) quality.start(visit,link,ua,country);
        if (monitored || (SiteWorkspaceContext.primary() && !traffic.isEmpty())) result.put("visitId", visit);
        return result;
    }
    private void rate(HttpSession session) { synchronized(session) { Long start=(Long)session.getAttribute("NOVA_AD_RATE_START");Integer count=(Integer)session.getAttribute("NOVA_AD_RATE_COUNT");if(start==null||System.currentTimeMillis()-start>3600000){start=System.currentTimeMillis();count=0;}if(count>=300)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"事件请求过于频繁");session.setAttribute("NOVA_AD_RATE_START",start);session.setAttribute("NOVA_AD_RATE_COUNT",count+1); } }
    /** 撤回偏好后停止该访客待发事件，并清理 Cookie 与会话归因。 */
    @Override
    @Transactional public void withdraw(HttpServletRequest request,HttpServletResponse response) {
        String visitor=visitor(request);if(visitor!=null){jdbc.update("UPDATE nova_ad_visitor SET consent=FALSE WHERE id=?",visitor);jdbc.update("UPDATE nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id JOIN nova_ad_visit v ON v.id=e.visit_id SET d.status='SKIPPED',d.message='访客撤回统计授权' WHERE v.visitor_id=? AND d.status IN ('PENDING','RETRY','READY','SENDING')",visitor);}
        HttpSession session=request.getSession();session.removeAttribute(COOKIE);session.removeAttribute("NOVA_AD_CURRENT_VISIT");session.setAttribute("NOVA_AD_DENIED",Boolean.TRUE);response.addHeader("Set-Cookie",COOKIE+"=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
    }
    @Override
    @Transactional public String viewContent(HttpServletRequest request,int drama,int episode) {
        if(MetaBotTraffic.excluded(request))return "";
        rate(request.getSession());catalog.validateEpisode(drama,episode);Map<String,Object> v=currentVisit();if(v==null)return "";
        Object page=request.getSession().getAttribute("NOVA_AD_CURRENT_VISIT");if(page==null)return "";
        return event(v.get("id").toString(),"ViewContent","view2:"+page+":"+drama+":"+episode,"","",0,"USD","live",drama+":"+episode);
    }
    @Override
    public void recordPlaybackStartup(HttpServletRequest request, PlaybackStartup value) {
        if (MetaBotTraffic.excluded(request)) return;
        if (value.visitId == null || !value.visitId.matches("[a-f0-9]{32}") || value.dramaId <= 0 || value.episode <= 0
            || value.outcome == null || value.elapsedMs < 0 || value.elapsedMs > 600000 || value.stages == null
            || value.stages.values().stream().anyMatch(ms -> ms == null || ms < 0 || ms > value.elapsedMs)
            || (value.outcome == PlaybackStartup.Outcome.PROMPT && (value.prompt == null || value.prompt.isEmpty()))
            || (value.prompt != null && value.prompt.values().stream().anyMatch(ms -> ms == null || ms < 0 || ms > value.elapsedMs))) {
            bad("首播诊断数据无效");
        }
        HttpSession session = request.getSession(false);
        String visitor = visitor(request);
        if (session == null || visitor == null || Boolean.TRUE.equals(session.getAttribute("NOVA_AD_DENIED"))) return;
        rate(session);
        List<Map<String, Object>> matches = jdbc.queryForList(
            "SELECT v.link_id,v.ua FROM nova_ad_visit v JOIN nova_ad_visitor u ON u.id=v.visitor_id "
                + "JOIN nova_ad_link l ON l.id=v.link_id WHERE v.id=? AND v.visitor_id=? AND u.consent=TRUE "
                + "AND v.created_at>=? AND l.drama_id=? AND l.episode=?",
            value.visitId, visitor, now().minusMinutes(15), value.dramaId, value.episode);
        if (matches.isEmpty()) return;
        // A visible button or a gesture is diagnostic only, never a new quality sample.
        if (value.outcome != PlaybackStartup.Outcome.PROMPT) quality.record(value);
        if (value.outcome == PlaybackStartup.Outcome.QUALITY) return;
        Map<String, Object> visit = matches.get(0);
        String ua = Objects.toString(visit.get("ua"), "");
        boolean facebook = ua.contains("FBAN/") || ua.contains("FBAV/") || ua.contains("FB_IAB/");
        boolean ios = ua.contains("iPhone") || ua.contains("iPad") || ua.contains("iPod");
        String browser = ua.contains("Instagram") ? "instagram" : !facebook ? "other"
            : ua.contains("Android") ? "facebook_android" : ios ? "facebook_ios" : "facebook_other";
        String message = "link=" + visit.get("link_id") + " browser=" + browser + " visit=" + value.visitId
            + " drama=" + value.dramaId + " episode=" + value.episode + " outcome=" + value.outcome + " stages_ms=" + value.stages
            + (value.prompt == null || value.prompt.isEmpty() ? "" : " prompt_ms=" + value.prompt);
        logs.record("INFO", "PLAYBACK", "PlaybackStartup", message, null, 0, value.elapsedMs);
    }
    @Override
    @Transactional
    public String loginPopup(HttpServletRequest request, String requestKey) {
        if (MetaBotTraffic.excluded(request)) return "";
        if (requestKey == null || !requestKey.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}")) {
            bad("弹窗请求标识无效");
        }
        HttpSession session = request.getSession();
        rate(session);
        if (Boolean.TRUE.equals(session.getAttribute("NOVA_AD_DENIED"))) return "";
        Map<String,Object> visit = currentVisit();
        if (visit == null) return "";
        return event(visit.get("id").toString(), "LoginPopupView", "login-popup:" + requestKey.toLowerCase(Locale.ROOT),
            "", "", 0, "USD", "live", "");
    }
    /** 记录真实展示的金币或时间套餐弹窗；游客身份由服务器解析，不允许客户端伪造成交。 */
    @Override
    @Transactional public String paywall(HttpServletRequest request,String subject,String kind,String requestKey,int drama,int episode) {
        if(MetaBotTraffic.excluded(request))return "";
        rate(request.getSession());
        if(!Arrays.asList("COINS","TIME").contains(kind)||requestKey==null||!requestKey.matches("[a-zA-Z0-9-]{16,64}"))bad("弹窗参数无效");
        if(drama==0&&episode==0) { /* 首页钱包没有剧集上下文。 */ }
        else if(drama>0&&episode>0)catalog.validateEpisode(drama,episode);
        else bad("弹窗剧集参数无效");
        String content=kind+(drama==0?"":":"+drama+":"+episode),id=uuid();
        jdbc.update("INSERT INTO nova_paywall_view(id,subject,request_key,kind,content_id,created_at) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE request_key=request_key",id,subject,requestKey,kind,content,now());
        Map<String,Object> saved=jdbc.queryForMap("SELECT * FROM nova_paywall_view WHERE subject=? AND request_key=?",subject,requestKey);
        if(!content.equals(saved.get("content_id")))throw new ResponseStatusException(HttpStatus.CONFLICT,"弹窗请求标识已用于其他展示");
        if(!id.equals(saved.get("id")))return saved.get("id").toString();
        jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,?,?,?)",subject,"COINS".equals(kind)?"COIN_PAYWALL":"TIME_PAYWALL",content,now());
        Map<String,Object> visit=currentVisit();
        if(visit!=null)event(visit.get("id").toString(),"PaywallView","paywall:"+id,subject,"",0,"USD","live",content);
        return id;
    }
    /** 仅正式注册产生注册事件。首次访问保留给获客分析，当前触点用于新转化。 */
    @Override
    @Transactional public void bindUser(String subject,boolean newlyRegistered) { bindUser(subject,newlyRegistered,"google"); }
    @Override
    @Transactional public void bindUser(String subject,boolean newlyRegistered,String method) {
        if(MetaBotTraffic.excluded(request()))return;
        Map<String,Object> current=activeTouch(subject);
        boolean registration=newlyRegistered && !AccountIdentityService.GUEST_CHECKOUT_REGISTRATION.equals(method);
        if(current!=null){
            String visit=current.get("id").toString();
            String first=jdbc.queryForObject("SELECT first_visit FROM nova_ad_visitor WHERE id=?",String.class,current.get("visitor_id"));
            if(visitRow(first)==null) first=visit;
            jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) VALUES (?,?,?) ON DUPLICATE KEY UPDATE last_visit=VALUES(last_visit)",subject,first,visit);
        }
        if(current!=null || newlyRegistered)marketing.captureUser(subject);
        if(registration)firstEvent(current==null?null:current.get("id").toString(),"CompleteRegistration",subject,"",0,"USD","live",method);
    }
    /** 订单创建时冻结归因；支付成功不能被另一个落地链接重新抢占。 */
    @Override
    @Transactional public void orderCreated(String subject,String id) {
        if(MetaBotTraffic.excluded(request()))return;
        HttpServletRequest req=request();if(req!=null&&req.getSession(false)!=null&&Boolean.TRUE.equals(req.getSession(false).getAttribute("NOVA_AD_DENIED")))return;
        Map<String,Object> order=jdbc.queryForMap("SELECT * FROM nova_payment_order WHERE id=? AND subject=?",id,subject);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_order WHERE order_id=?",Integer.class,id)>0)return;
        Map<String,Object> visit=activeTouch(subject);
        if(visit==null)return;
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,visit.get("id"),now());
        marketing.captureVisit(subject,visit.get("id").toString());
    }
    /** 套餐金额按钮的一次主动点击；重试沿用请求键，金额和归因只能来自所属订单。 */
    @Override
    @Transactional public String checkoutClicked(HttpServletRequest request,String subject,String id,String requestKey) {
        if(MetaBotTraffic.excluded(request))return "";
        rate(request.getSession());
        if(id==null||!id.matches("[a-f0-9]{32}")||requestKey==null||!requestKey.matches("[a-zA-Z0-9-]{16,64}"))bad("付费点击参数无效");
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND subject=?",id,subject);
        if(orders.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");
        List<String> visits=jdbc.queryForList("SELECT a.visit_id FROM nova_ad_order a JOIN nova_payment_order o ON o.id=a.order_id "+
            "WHERE a.order_id=? AND o.status='PENDING' AND o.expires_at>UTC_TIMESTAMP(3) AND "+SubmittedCardPayment.activePurchase("o"),String.class,id);
        Map<String,Object> order=orders.get(0);
        String visit=visits.isEmpty()||Boolean.TRUE.equals(request.getSession().getAttribute("NOVA_AD_DENIED"))?null:visits.get(0);
        if(visit==null)return "";
        String mode="stripe_test".equals(order.get("mode"))?"mock":"mock".equals(order.get("mode"))?"intent_mock":"live";
        Long link=jdbc.queryForObject("SELECT link_id FROM nova_ad_visit WHERE id=?",Long.class,visit);
        String day=AdminTime.today().toString();
        String existing=firstConversion.checkoutEvent(subject,mode,link,day);
        if(existing!=null)return existing;
        String key="checkout2:"+mode+":"+day+":"+link+":"+ConversionPayloadBuilder.hash(subject);
        return event(visit,"InitiateCheckout",key,subject,id,((Number)order.get("price_minor")).intValue(),
            order.get("currency").toString(),mode,order.get("product_id").toString());
    }
    /** 由订单结算事务调用；各平台按账户当天的第一笔主动付款回传。 */
    @Override
    @Transactional public void orderPaid(String id) {
        Map<String,Object> order=jdbc.queryForMap("SELECT * FROM nova_payment_order WHERE id=? FOR UPDATE",id);
        if(!"PAID".equals(order.get("status")) || "RENEWAL".equals(order.get("charge_type")))return;
        List<Map<String,Object>> attribution=jdbc.queryForList(
            "SELECT a.visit_id,l.platform FROM nova_ad_order a JOIN nova_ad_visit v ON v.id=a.visit_id "
                + "JOIN nova_ad_link l ON l.id=v.link_id WHERE a.order_id=?",id);
        Map<String,Object> touch=attribution.isEmpty()?Collections.emptyMap():attribution.get(0);
        String visit=(String)touch.get("visit_id");
        String subject=order.get("subject").toString(),currency=order.get("currency").toString(),content=order.get("product_id").toString();
        int amount=((Number)order.get("price_minor")).intValue();
        String mode="mock".equals(order.get("mode"))&&billing.isMockConversionsEnabled()?"mock_live":order.get("mode").toString();
        if("stripe_test".equals(mode))mode="mock";
        // 所有正式通道归一为 live 事件，订单本身仍保存 paypal 等真实通道标识。
        if(!"mock".equals(mode)&&!"mock_live".equals(mode))mode="live";
        if("live".equals(mode)&&visit!=null){
            if(amount<=0||!"INITIAL".equals(order.get("charge_type")))return;
            String key=firstConversion.dailyPurchaseKey(order);
            if(key==null)return;
            // 同一订单有旧版成交事件时保留原事件编号。
            if(Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM nova_ad_event WHERE visit_id=? AND order_id=? AND event_name='Purchase')",
                Boolean.class,visit,id)))return;
            String eventId=uuid();
            firstConversion.reserve(subject,"Purchase",mode,eventId);
            event(visit,"Purchase",key,subject,id,amount,currency,mode,content,eventId);
            return;
        }
        firstEvent(visit,"Purchase",subject,id,amount,currency,mode,content);
    }
    private String firstEvent(String visit,String name,String subject,String order,int amount,String currency,String mode,String content) {
        String id=uuid(),claimed=firstConversion.reserve(subject,name,mode,id);
        // Old guest checkouts occupied the registration slot. Pin the new member's own
        // click for reporting without sending a second registration to the ad platform.
        if(!id.equals(claimed) && "CompleteRegistration".equals(name) && claimed!=null &&
            jdbc.update("UPDATE nova_ad_first_conversion fc JOIN nova_ad_event old_event ON old_event.id=fc.event_id "+
                "SET fc.event_id=?,fc.occurred_at=? WHERE fc.subject=? AND fc.event_name='CompleteRegistration' "+
                "AND fc.channel='live' AND fc.event_id=? AND old_event.subject=fc.subject "+
                "AND old_event.event_name='CompleteRegistration' AND old_event.content_id=?",
                id,now(),subject,claimed,AccountIdentityService.GUEST_CHECKOUT_REGISTRATION)==1) {
            return visit==null?"":recordEvent(visit,name,RegistrationSql.REGISTRATION_KEY+id,subject,order,amount,currency,mode,content,id,false);
        }
        if(!id.equals(claimed)){List<String> existing=jdbc.queryForList("SELECT id FROM nova_ad_event WHERE id=?",String.class,claimed);return existing.isEmpty()?"":existing.get(0);}
        if(visit==null)return "";
        String prefix="CompleteRegistration".equals(name)?RegistrationSql.REGISTRATION_KEY:"first:";
        return event(visit,name,prefix+id,subject,order,amount,currency,mode,content,id);
    }
    private String event(String visit,String name,String key,String subject,String order,int amount,String currency,String mode,String content) {
        return event(visit,name,key,subject,order,amount,currency,mode,content,uuid());
    }
    private String event(String visit,String name,String key,String subject,String order,int amount,String currency,String mode,String content,String id) {
        return recordEvent(visit,name,key,subject,order,amount,currency,mode,content,id,true);
    }
    private String recordEvent(String visit,String name,String key,String subject,String order,int amount,String currency,String mode,String content,String id,boolean enqueue) {
        List<String> previous=jdbc.queryForList("SELECT id FROM nova_ad_event WHERE dedupe_key=?",String.class,key);if(!previous.isEmpty())return previous.get(0);
        Map<String,Object> v=jdbc.queryForMap("SELECT v.link_id,l.platform FROM nova_ad_visit v JOIN nova_ad_link l ON l.id=v.link_id WHERE v.id=?",visit);
        String platform=Objects.toString(v.get("platform"),"");
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,subject,order_id,value_minor,currency,mode,content_id,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE dedupe_key=dedupe_key",id,key,name,visit,v.get("link_id"),subject,order,amount,currency,mode,content,now());
        String persisted=jdbc.queryForObject("SELECT id FROM nova_ad_event WHERE dedupe_key=? FOR UPDATE",String.class,key);if(!id.equals(persisted))return persisted;
        // 广告平台与链接必须一致，指定像素优先，否则回传产品下同平台的所有启用像素。
        if(enqueue && ConversionPayloadBuilder.canDeliver(platform,name) && !"mock".equals(mode))jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,next_attempt,updated_at) SELECT ?,p.id,?,? FROM nova_ad_pixel p JOIN nova_ad_product a ON a.id=p.product_id JOIN nova_ad_link l ON l.product_id=p.product_id WHERE l.id=? AND l.enabled=TRUE AND l.deleted=FALSE AND a.enabled=TRUE AND p.enabled=TRUE AND p.platform=l.platform AND l.platform=? AND (l.pixel_id IS NULL OR l.pixel_id=p.id)",id,now(),now(),v.get("link_id"),platform);
        return id;
    }
    @Override
    public Map<String,Object> logs(int page,String traffic,String status) {return logs(page,30,traffic,status);}
    @Override
    public Map<String,Object> logs(int page,int size,String traffic,String status) {
        Pagination.validate(page,size);
        if(page<1||page>100000)bad("页码无效");text(traffic,40);if(!status.isEmpty()&&!Arrays.asList("PENDING","RETRY","SENDING","READY","SENT","FAILED","SKIPPED","TEST","INTERNAL").contains(status))bad("状态无效");
        String base=" FROM nova_ad_event e JOIN nova_ad_link l ON l.id=e.link_id JOIN nova_ad_visit v ON v.id=e.visit_id LEFT JOIN nova_ad_delivery d ON d.event_id=e.id LEFT JOIN nova_ad_pixel p ON p.id=d.pixel_id WHERE (?='' OR l.traffic_id=?) AND (?='' OR COALESCE(d.status,CASE WHEN e.mode='mock' THEN 'TEST' ELSE 'INTERNAL' END)=?)";
        Map<String,Object> result=new LinkedHashMap<>();result.put("total",jdbc.queryForObject("SELECT COUNT(*)"+base,Long.class,traffic,traffic,status,status));page=Pagination.current(page,size,((Number)result.get("total")).longValue());result.put("page",page);result.put("size",size);
        result.put("items",jdbc.queryForList("SELECT e.id AS eventId,e.event_name,e.mode,e.order_id,e.value_minor,e.currency,e.content_id,e.created_at,l.traffic_id,l.name AS link_name,JSON_UNQUOTE(JSON_EXTRACT(v.params,'$.campaign_id')) AS campaignId,JSON_UNQUOTE(JSON_EXTRACT(v.params,'$.adset_id')) AS adsetId,JSON_UNQUOTE(JSON_EXTRACT(v.params,'$.ad_id')) AS adId,p.name AS pixel_name,p.platform,d.id AS deliveryId,d.attempts,d.message,COALESCE(d.status,CASE WHEN e.mode='mock' THEN 'TEST' ELSE 'INTERNAL' END) AS status"+base+" ORDER BY e.created_at DESC,d.id DESC LIMIT ? OFFSET ?",traffic,traffic,status,status,size,(page-1)*size));return result;
    }
    @Override
    public void retry(long id) {
        List<Map<String,Object>> events=jdbc.queryForList("SELECT e.*,p.platform FROM nova_ad_event e JOIN nova_ad_delivery d ON d.event_id=e.id JOIN nova_ad_pixel p ON p.id=d.pixel_id WHERE d.id=?",id);
        if(events.isEmpty())bad("未找到回传任务");
        Map<String,Object> event=events.get(0);
        if(!ConversionPayloadBuilder.canDeliver((String)event.get("platform"),(String)event.get("event_name"))
            || !firstConversion.allows(event))bad("该事件不符合回传重试条件");
        int n=jdbc.update("UPDATE nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id SET d.status='PENDING',d.attempts=0,d.next_attempt=?,d.message='',d.updated_at=? WHERE d.id=? AND d.status IN ('FAILED','RETRY','READY') AND e.event_name=?",now(),now(),id,event.get("event_name"));if(n==0)bad("只有失败、等待重试或待发送的转化可以重试");
    }
    /** 返回脱敏的协议预览，方便管理员审核事件格式；IP、UA、点击标识和用户哈希均替换为占位符。 */
    @Override
    public Map<String,Object> preview(long id,ConversionPayloadBuilder builder) {
        Map<String,Object> d=row("nova_ad_delivery",id),p=row("nova_ad_pixel",number(d.get("pixel_id")));
        Map<String,Object> e=jdbc.queryForMap("SELECT e.*,l.traffic_id FROM nova_ad_event e JOIN nova_ad_link l ON l.id=e.link_id WHERE e.id=?",d.get("event_id"));
        Map<String,Object> v=jdbc.queryForMap("SELECT * FROM nova_ad_visit WHERE id=?",e.get("visit_id"));
        Map<String,Object> params=decode(v.get("params").toString());
        Map<String,Object> payload=builder.payload(e,p,v,params);
        // 协议本身留在内存，返回浏览器前按字段递归脱敏，不包含任何 Access Token/API Secret。
        redact(payload);return payload;
    }
    @SuppressWarnings("unchecked") private void redact(Object value) {
        if(value instanceof Map){Map<String,Object> m=(Map<String,Object>)value;for(String k:new ArrayList<>(m.keySet())){
            if(Arrays.asList("external_id","client_ip_address","client_user_agent","ip","user_agent","fbp","fbc","ttclid","gclid","client_id","user_id").contains(k))m.put(k,"[REDACTED]");else redact(m.get(k));
        }}else if(value instanceof List)for(Object v:(List<?>)value)redact(v);
    }
}
