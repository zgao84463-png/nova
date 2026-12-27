package com.shortdrama.controller;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import java.time.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 管理员投流链接、产品像素、漏斗与回传日志管理，所有方法校验独立管理员会话。 */
@RestController
@RequestMapping("/api/admin/traffic")
public class AdminTrafficController {
    private final AdminAccessService access;private final TrafficService traffic;private final ConversionPayloadBuilder builder;
    private final ConversionQueueService queue;
    @GetMapping("/delivery-health") public R health(HttpSession session){
        access.requireAdmin(session);
        return R.data(queue.health());
    }
    public AdminTrafficController(ConversionQueueService queue,AdminAccessService access,TrafficService traffic,ConversionPayloadBuilder builder){this.queue=queue;this.access=access;this.traffic=traffic;this.builder=builder;}
    @GetMapping("/options") public R options(HttpSession s){access.requireAdmin(s);return R.data(traffic.options());}
    @GetMapping("/links") public R links(HttpSession s,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="") String platform,@RequestParam(defaultValue="") String q){access.requireAdmin(s);LocalDate date=AdminTime.today();return R.data(traffic.links(from==null?date.minusDays(29).toString():from,to==null?date.toString():to,platform,q));}
    @GetMapping("/links-page") public R linksPage(HttpSession s,@RequestParam Map<String,String> values){access.requireAdmin(s);TrafficAnalyticsService.Filter f=new TrafficAnalyticsService.Filter(values);return R.data(traffic.linksPage(values.getOrDefault("from",AdminTime.today().minusDays(29).toString()),values.getOrDefault("to",AdminTime.today().toString()),values.getOrDefault("platform",""),values.getOrDefault("q",""),Integer.parseInt(values.getOrDefault("page","1")),Integer.parseInt(values.getOrDefault("size","20"))));}
    @PostMapping("/links") public R link(HttpSession s,@RequestBody Map<String,Object> v){access.requireAdmin(s);return R.data(traffic.saveLink(null,v));}
    @PutMapping("/links/{id}") public R link(HttpSession s,@PathVariable long id,@RequestBody Map<String,Object> v){access.requireAdmin(s);traffic.saveLink(id,v);return R.ok();}
    @DeleteMapping("/links/{id}") public R remove(HttpSession s,@PathVariable long id){access.requireAdmin(s);traffic.deleteLink(id);return R.ok();}
    @PostMapping("/products") public R product(HttpSession s,@RequestBody Map<String,Object> v){access.requireAdmin(s);traffic.saveProduct(null,v);return R.ok();}
    @PutMapping("/products/{id}") public R product(HttpSession s,@PathVariable long id,@RequestBody Map<String,Object> v){access.requireAdmin(s);traffic.saveProduct(id,v);return R.ok();}
    @DeleteMapping("/products/{id}") public R product(HttpSession s,@PathVariable long id){access.requireAdmin(s);traffic.deleteProduct(id);return R.ok();}
    @PostMapping("/pixels") public R pixel(HttpSession s,@RequestBody Map<String,Object> v){access.requireAdmin(s);traffic.savePixel(null,v);return R.ok();}
    @PutMapping("/pixels/{id}") public R pixel(HttpSession s,@PathVariable long id,@RequestBody Map<String,Object> v){access.requireAdmin(s);traffic.savePixel(id,v);return R.ok();}
    @PostMapping("/pixels/{id}/test") public R testPixel(HttpSession s,@PathVariable long id){access.requireAdmin(s);return R.data(traffic.testPixel(id,null));}
    @DeleteMapping("/pixels/{id}") public R pixel(HttpSession s,@PathVariable long id){access.requireAdmin(s);traffic.deletePixel(id);return R.ok();}
    @GetMapping("/logs") public R logs(HttpSession s,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="30") int size,@RequestParam(defaultValue="") String trafficId,@RequestParam(defaultValue="") String status){access.requireAdmin(s);return R.data(traffic.logs(page,size,trafficId,status));}
    @PostMapping("/logs/{id}/retry") public R retry(HttpSession s,@PathVariable long id){access.requireAdmin(s);traffic.retry(id);return R.ok();}
    @GetMapping("/logs/{id}/preview") public R preview(HttpSession s,@PathVariable long id){access.requireAdmin(s);return R.data(traffic.preview(id,builder));}
}
