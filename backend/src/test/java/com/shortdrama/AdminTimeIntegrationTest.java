package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

/** UTC-7 reporting boundaries against an isolated database; all fixtures roll back. */
@SpringBootTest(properties={"app.logs.enabled=false","app.logs.archive-enabled=false","app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@Transactional
class AdminTimeIntegrationTest {
    @Autowired AdminOrderService orders;
    @Autowired TrafficAnalyticsService traffic;
    @Autowired TrafficService links;
    @Autowired WatchAnalyticsService watch;
    @Autowired AdminSearchService search;
    @Autowired CommentService comments;
    @Autowired SystemLogService logs;
    @Autowired LogMaintenanceService archives;
    @Autowired AdminCatalogService catalog;
    @Autowired JdbcTemplate jdbc;
    final LocalDate day=LocalDate.of(2025,2,15);
    String subject,marker;
    int drama;
    String id(){return UUID.randomUUID().toString().replace("-","");}
    long n(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    @SuppressWarnings("unchecked") Map<String,Object> summary(Map<String,Object> report){return (Map<String,Object>)report.get("summary");}
    @SuppressWarnings("unchecked") List<Map<String,Object>> items(Map<String,Object> page){return (List<Map<String,Object>>)page.get("items");}
    Map<String,String> filter(){Map<String,String> f=new HashMap<>();f.put("from",day.toString());f.put("to",day.toString());return f;}
    LocalDateTime[] boundaries(){return new LocalDateTime[]{day.atTime(6,59,59),day.atTime(7,0),day.plusDays(1).atTime(6,59,59),day.plusDays(1).atTime(7,0)};}
    @BeforeEach void setup(){
        marker="tz-"+id();subject=marker;
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind,created_at) VALUES (?,?,?,'EMAIL',FROM_UNIXTIME(?))",subject,marker,marker+"@example.test",AdminTime.epochStart(day));
        drama=TestCatalogFixture.create(catalog,jdbc,marker,"Timezone boundary fixture");
    }
    @Test void fixedOffsetCalendarAndSerialization(){
        assertEquals(day.atTime(7,0),AdminTime.utcStart(day));
        assertEquals(ZoneOffset.ofHours(-7),ZoneId.of(AdminTime.ZONE).getRules().getOffset(Instant.parse("2025-01-01T00:00:00Z")));
        assertEquals(ZoneOffset.ofHours(-7),ZoneId.of(AdminTime.ZONE).getRules().getOffset(Instant.parse("2025-07-01T00:00:00Z")));
        assertEquals("2025-02-15T07:00:00Z",AdminTime.isoUtc(java.sql.Timestamp.valueOf(day.atTime(7,0))));
    }
    @Test void orderListRevenueAndTrendShareTheSameLocalDay(){
        for(LocalDateTime time:boundaries())jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at) VALUES (?,?,?,'tz-test','tz-test','COINS',125,'USD',0,0,'mock','PAID',?,?,?)",id(),subject,id(),time,time.plusHours(1),time);
        Map<String,String> f=filter();f.put("subject",subject);
        Map<String,Object> report=orders.report(f,RevenueAccess.ADMIN),s=summary(report);
        assertEquals(AdminTime.ZONE,report.get("timezone"));assertEquals(2,n(s,"totalOrders"));assertEquals(2,n(s,"paidOrders"));assertEquals(250,n(s,"revenueMinor"));assertEquals(2,n(orders.orders(f,RevenueAccess.ADMIN),"total"));
        List<Map<String,Object>> trend=(List<Map<String,Object>>)report.get("trend");assertEquals(1,trend.size());assertEquals(day.toString(),trend.get(0).get("day").toString());
        f.put("registeredFrom",day.toString());f.put("registeredTo",day.toString());assertEquals(2,n(orders.orders(f,RevenueAccess.ADMIN),"total"));
        f.put("registeredTo",day.minusDays(1).toString());f.put("registeredFrom",day.minusDays(1).toString());assertEquals(0,n(orders.orders(f,RevenueAccess.ADMIN),"total"));
    }
    @Test void timestampUserJobAndCommentFiltersUseEpochBoundaries(){
        for(LocalDateTime time:boundaries()){
            String user=marker+id();long epoch=time.toEpochSecond(ZoneOffset.UTC);
            jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind,created_at) VALUES (?,?,?,'GOOGLE',FROM_UNIXTIME(?))",user,marker,marker+"@example.test",epoch);
            jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,status,source_path,created_by,created_at) VALUES (?,1,?,'tz.mp4','COMPLETED','','tz-test',FROM_UNIXTIME(?))",drama,marker,epoch);
            jdbc.update("INSERT INTO nova_comment(id,drama_id,subject,content,status,created_at) VALUES (?,?,?,?,'PENDING',FROM_UNIXTIME(?))",id(),drama,subject,marker,epoch);
        }
        Map<String,String> f=filter();f.put("q",marker);f.put("accountKind","GOOGLE");assertEquals(2,n(search.users(f,RevenueAccess.ADMIN),"total"));
        f.remove("accountKind");assertEquals(2,n(search.jobs(f),"total"));assertEquals(2,n(comments.search(f),"total"));
    }
    @Test void trafficFactTrendDetailsAndLinkTotalsAgreeAtMidnight(){
        jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,TRUE)",marker);
        long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,marker);
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,operator_name,product_id,drama_id,created_at) VALUES (?,?,'facebook',?,?,?,?)","t"+id(),marker,marker,product,drama,day.atTime(7,0));
        long link=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,marker);
        for(LocalDateTime time:boundaries())jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','https://example.test/','','',?)",id(),id(),link,time);
        Map<String,String> f=filter();f.put("operator",marker);Map<String,Object> report=traffic.report(f);
        assertEquals(AdminTime.ZONE,report.get("timezone"));assertEquals(2,n(summary(report),"visits"));
        List<Map<String,Object>> trend=(List<Map<String,Object>>)report.get("trend");assertEquals(1,trend.size());assertEquals(day.toString(),trend.get(0).get("day"));
        f.put("type","visits");assertEquals(2,n(traffic.details(f),"total"));assertEquals(2,n(items(links.linksPage(f)).get(0),"visitors"));
    }
    @Test void watchSummaryTrendAndSessionTimestampsAgree(){
        for(LocalDateTime time:boundaries())jdbc.update("INSERT INTO nova_watch_session(id,subject,drama_id,episode_number,sequence_number,last_event,started_at,received_at,occurred_at,updated_at) VALUES (?,?,?,1,1,'START',?,?,?,?)",id(),subject,drama,time,time,time,time);
        Map<String,String> f=filter();f.put("dramaId",String.valueOf(drama));Map<String,Object> report=watch.report(f);
        assertEquals(2,n(summary(report),"sessions"));assertEquals(2,n(watch.sessions(f),"total"));
        List<Map<String,Object>> trend=(List<Map<String,Object>>)report.get("trend");assertEquals(1,trend.size());assertEquals(day.toString(),trend.get(0).get("day"));
        assertTrue(items(watch.sessions(f)).get(0).get("startedAt").toString().endsWith("Z"));
    }
    @Test void liveLogsAndArchivePartitionsIncludeAdjacentUtcDays(){
        for(LocalDateTime time:boundaries()){
            Map<String,Object> row=new LinkedHashMap<>();row.put("id",id());row.put("created_at",time.toString());row.put("level","INFO");row.put("category","APPLICATION");row.put("module","test");row.put("trace_id","");row.put("method","GET");row.put("path","/test");row.put("status",200);row.put("duration_ms",0);row.put("actor","ADMIN");row.put("message",marker);row.put("exception_class","");row.put("reason","");row.put("stack","");logs.persist(row);
        }
        Map<String,String> f=filter();f.put("q",marker);Map<String,Object> result=logs.search(f);assertEquals(2,n(result,"total"));assertTrue(items(result).get(0).get("created_at").toString().endsWith("Z"));
        for(int i=-1;i<=2;i++)jdbc.update("INSERT INTO nova_log_archive(id,log_day,record_count,bytes,sha256,r2_key,created_at) VALUES (?,?,1,1,?,'test',?)",id(),day.plusDays(i),String.join("",Collections.nCopies(64,"a")),day.atTime(12,0));
        List<Map<String,Object>> found=items(archives.archives(filter()));
        assertTrue(found.stream().anyMatch(r->day.toString().equals(r.get("log_day").toString())));
        assertTrue(found.stream().anyMatch(r->day.plusDays(1).toString().equals(r.get("log_day").toString())));
        assertFalse(found.stream().anyMatch(r->day.minusDays(1).toString().equals(r.get("log_day").toString())||day.plusDays(2).toString().equals(r.get("log_day").toString())));
    }
}
