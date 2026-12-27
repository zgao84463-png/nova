package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 管理员维护投手；子账户查询及管理强制使用会话归属。 */
@RestController
@RequestMapping("/api/admin")
public class AdminOperatorController {
    private final AdminAccessService access;private final OperatorService operators;private final TrafficAnalyticsService analytics;
    private final AdminCatalogService catalog;
    public AdminOperatorController(AdminAccessService access,OperatorService operators,TrafficAnalyticsService analytics,AdminCatalogService catalog){this.access=access;this.operators=operators;this.analytics=analytics;this.catalog=catalog;}
    /** 投手可查看片库；新增、修改、删除和上传仍走管理员专用接口。 */
    @GetMapping("/operator/library") public R library(HttpSession s,@RequestParam(defaultValue="false") boolean compact){
        operators.requireOperator(s);return R.data(compact?catalog.librarySummary():catalog.readOnlyLibrary());
    }
    @GetMapping("/operator/library/{id}/episodes") public R libraryEpisodes(HttpSession s,@PathVariable int id){
        operators.requireOperator(s);return R.data(catalog.libraryEpisodes(id));
    }
    @GetMapping("/operators") public R list(@RequestParam Map<String,String> q,HttpSession s){access.requireAdmin(s);return R.data(operators.list(q));}
    @PostMapping("/operators") public R create(@RequestBody Map<String,Object> value,HttpSession s){access.requireAdmin(s);operators.save(null,value);return R.ok();}
    @PutMapping("/operators/{id}") public R save(@PathVariable long id,@RequestBody Map<String,Object> value,HttpSession s){access.requireAdmin(s);operators.save(id,value);return R.ok();}
    @GetMapping("/operators/links") public R links(@RequestParam(required=false) Long operatorId,@RequestParam Map<String,String> q,HttpSession s){access.requireAdmin(s);return R.data(operators.links(operatorId,q));}
    @PutMapping("/operators/links/{id}") public R assign(@PathVariable long id,@RequestBody Map<String,Long> value,HttpSession s){
        access.requireAdmin(s);
        if(!value.containsKey("operatorId")||!value.containsKey("expectedOperatorId"))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"请刷新链接列表后重新确认归属");
        operators.assign(id,value.get("operatorId"),value.get("expectedOperatorId"));
        return R.ok();
    }
    @GetMapping("/operator/links") public R ownLinks(@RequestParam Map<String,String> q,HttpSession s){return R.data(operators.links(operators.requireOperator(s),q));}
    @GetMapping("/operator/analytics/options") public R options(HttpSession s){return R.data(operators.options(operators.requireOperator(s)));}
    @GetMapping("/operator/traffic/options") public R trafficOptions(HttpSession s){return R.data(operators.trafficOptions(operators.requireOperator(s)));}
    @GetMapping("/operator/traffic/links") public R trafficLinks(@RequestParam Map<String,String> q,HttpSession s){return R.data(operators.trafficLinks(operators.requireOperator(s),q));}
    @PostMapping("/operator/traffic/{resource:links|products|pixels}") public R createTraffic(@PathVariable String resource,@RequestBody Map<String,Object> v,HttpSession s){Map<String,Object> result=operators.saveTrafficResource(operators.requireOperator(s),resource,null,v);return result==null?R.ok():R.data(result);}
    @PutMapping("/operator/traffic/{resource:links|products|pixels}/{id}") public R saveTraffic(@PathVariable String resource,@PathVariable long id,@RequestBody Map<String,Object> v,HttpSession s){operators.saveTrafficResource(operators.requireOperator(s),resource,id,v);return R.ok();}
    @DeleteMapping("/operator/traffic/{resource:links|products|pixels}/{id}") public R deleteTraffic(@PathVariable String resource,@PathVariable long id,HttpSession s){operators.deleteTrafficResource(operators.requireOperator(s),resource,id);return R.ok();}
    @PostMapping("/operator/traffic/pixels/{id}/test") public R testPixel(@PathVariable long id,HttpSession s){return R.data(operators.testTrafficPixel(operators.requireOperator(s),id));}
    private Map<String,String> scope(Map<String,String> query,HttpSession session){long owner=operators.requireOperator(session);com.shortdrama.utils.MarketingMetricAccess.check(query);Map<String,String> q=new HashMap<>(query);q.put("operatorId",String.valueOf(owner));q.put("initialPaymentsOnly","true");return q;}
    @GetMapping("/operator/analytics/report") public R report(@RequestParam Map<String,String> q,HttpSession s){
        Map<String,Object> data=analytics.report(scope(q,s));
        @SuppressWarnings("unchecked") Map<String,Object> summary=(Map<String,Object>)data.get("summary");
        if(summary!=null)summary.remove("renewalSuccess");
        return R.data(data);
    }
    @GetMapping("/operator/analytics/groups") public R groups(@RequestParam Map<String,String> q,HttpSession s){return R.data(analytics.groups(scope(q,s)));}
    @GetMapping("/operator/analytics/details") public R details(@RequestParam Map<String,String> q,HttpSession s){
        Map<String,Object> data=analytics.details(scope(q,s));
        @SuppressWarnings("unchecked") List<Map<String,Object>> rows=(List<Map<String,Object>>)data.get("items");
        for(Map<String,Object> row:rows)for(String key:Arrays.asList("subject","visitor_id","source_url","message","pixel_name","pixel_code"))row.remove(key);
        return R.data(data);
    }
}
