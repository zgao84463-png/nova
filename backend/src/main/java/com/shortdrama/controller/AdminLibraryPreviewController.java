package com.shortdrama.controller;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
/** 后台只读预览独立鉴权，不调用观众解锁或观看计数。 */
@RestController @RequestMapping("/api/admin")
public class AdminLibraryPreviewController {
    private final AdminAccessService access;private final OperatorService operators;private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private CatalogTitleService titles;
    public AdminLibraryPreviewController(AdminAccessService access,OperatorService operators,JdbcTemplate jdbc){this.access=access;this.operators=operators;this.jdbc=jdbc;}
    private void requireReader(HttpSession s,String... keys){
        if(s.getAttribute(StaffAccessService.ID)!=null) access.requireAny(s,keys);
        else if(!access.isAdmin(s))operators.requireOperator(s);
    }
    @GetMapping("/catalog-titles") public R titles(HttpSession s){requireReader(s,"library.view","home.view","taxonomy.view","marketing.view","comments.view","watch.view","traffic.view");return R.data(titles.titles());}
    @GetMapping("/operator/library/{dramaId}/episodes/{number}/playback") public R playback(@PathVariable int dramaId,@PathVariable int number,HttpSession s){
        requireReader(s,"library.preview");List<Map<String,Object>> rows=jdbc.queryForList("SELECT number,title,video_url videoUrl FROM nova_episode WHERE drama_id=? AND number=?",dramaId,number);
        if(rows.isEmpty()||rows.get(0).get("videoUrl")==null||rows.get(0).get("videoUrl").toString().trim().isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"该集暂无可播放视频");
        return R.data(rows.get(0));
    }
}
