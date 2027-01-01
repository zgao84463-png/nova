package com.shortdrama.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.shortdrama.dao.DramaDao;
import com.shortdrama.dao.EpisodeDao;
import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.DramaEntity;
import com.shortdrama.entity.EpisodeEntity;
import com.shortdrama.entity.TranscodeJobEntity;
import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.AdminCatalogService;
import com.shortdrama.service.AdminUserService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.utils.R;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.servlet.http.HttpSession;

/** 管理后台接口：片库 CRUD、类型标签、用户管理、视频上传和转码任务查询。所有方法都要求管理员身份。 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private final AdminAccessService access;
    private final DramaDao dramas;
    private final EpisodeDao episodes;
    private final TranscodeJobDao jobs;
    private final com.shortdrama.service.VideoUploadService uploads;
    private final AdminCatalogService catalogAdmin;
    private final AdminUserService users;
    private final com.shortdrama.service.AdminTaxonomyService taxonomy;
    public AdminController(AdminAccessService access, DramaDao dramas, EpisodeDao episodes, TranscodeJobDao jobs,
            com.shortdrama.service.VideoUploadService uploads, AdminCatalogService catalogAdmin, AdminUserService users, com.shortdrama.service.AdminTaxonomyService taxonomy) {
        this.access = access; this.dramas = dramas; this.episodes = episodes; this.jobs = jobs; this.uploads = uploads; this.catalogAdmin = catalogAdmin; this.users = users; this.taxonomy = taxonomy;
    }
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.StaffAccessService staff;
    /** 返回当前用户的管理员状态，便于前端决定是否展示后台入口。 */
    @GetMapping("/me")
    public R me(@AuthenticationPrincipal OidcUser user, HttpSession session) {
        Map<String,Object> out=new LinkedHashMap<>();boolean admin=access.isAdmin(user,session);out.put("admin",admin);
        Map<String,Object> employee=admin?null:staff.current(session);
        Map<String,Object> operator=admin || employee!=null?null:operators.current(session);
        out.put("operator",operator);
        out.put("staff",employee);
        out.put("role",admin?"ADMIN":employee!=null?"STAFF":operator!=null?"OPERATOR":"");
        return R.data(out);
    }
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.OperatorService operators;
    /** 独立管理员账号登录，不依赖 Google。 */
    private final AdminLoginLimiter loginLimiter=new AdminLoginLimiter();
    @PostMapping("/login") public R login(@RequestBody Login value, javax.servlet.http.HttpServletRequest request,
                                         javax.servlet.http.HttpServletResponse response) {
        String source=AdminLoginLimiter.source(request);
        if(!loginLimiter.acquire(source,System.nanoTime())){
            response.setStatus(429);
            response.setHeader("Retry-After","6");
            return R.error(429,"登录请求过于频繁，请稍后再试");
        }
        boolean success=false;
        try {
            access.login(value.getUsername(),value.getPassword(),request.getSession());
            request.changeSessionId();
            success=true;
            return R.data(Collections.singletonMap("username",value.getUsername()));
        } finally { loginLimiter.release(source,success); }
    }
    /** 清除管理员会话。 */
    @PostMapping("/logout") public R logout(HttpSession session) { access.logout(session); return R.ok(); }
    /** 返回片库管理列表及任务统计。 */
    @GetMapping("/overview")
    public R overview(@AuthenticationPrincipal OidcUser user, HttpSession session) {
        access.requireAny(session,"library.view","home.view","taxonomy.view");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sharedCatalog",com.shortdrama.config.SharedCatalogContext.enabled());
        data.put("dramaCount", dramas.selectCount(null)); data.put("episodeCount", episodes.selectCount(null));
        if(!access.isAdmin(session)) return R.data(data);
        data.put("activeJobs", jobs.selectCount(new QueryWrapper<TranscodeJobEntity>().in("status", Arrays.asList("UPLOADING", "QUEUED", "PROCESSING"))));
        data.put("jobs", jobs.selectList(new QueryWrapper<TranscodeJobEntity>().orderByDesc("id").last("LIMIT 20")));
        return R.data(data);
    }
    /** 报表筛选只提供剧目编号和标题，避免为筛选器授予片库访问权限。 */
    @GetMapping("/drama-options")
    public R dramaOptions(HttpSession session) {
        access.requireAny(session,"traffic.view","watch.view","comments.view");
        return R.data(dramas.selectMaps(new QueryWrapper<DramaEntity>().select("id","title","en").orderByAsc("id")));
    }
    /** 返回所有短剧和剧集，管理页面用于选择上传目标。 */
    @GetMapping("/dramas")
    public R dramas(@AuthenticationPrincipal OidcUser user, HttpSession session,
                    @RequestParam(defaultValue="false") boolean compact) {
        if (compact) access.requireAny(session,"library.view","home.view","taxonomy.view");
        else access.requireAdmin(session);
        List<Map<String, Object>> result = new ArrayList<>();
        Map<Integer,Boolean> publication=com.shortdrama.config.SharedCatalogContext.enabled()?sharedCatalog.publication():Collections.emptyMap();
        List<DramaEntity> library=dramas.selectList(new QueryWrapper<DramaEntity>().orderByAsc("id"));
        Map<Integer,List<EpisodeEntity>> byDrama=new HashMap<>();
        Map<Integer,List<Integer>> numbers=new HashMap<>();
        if(compact && !library.isEmpty()){
            // The upload form needs conflict detection, but only an open editor needs media URLs.
            for(EpisodeEntity ep:episodes.selectList(new QueryWrapper<EpisodeEntity>().select("drama_id","number").orderByAsc("drama_id","number")))
                numbers.computeIfAbsent(ep.getDramaId(),k->new ArrayList<>()).add(ep.getNumber());
        }else if(!library.isEmpty()){
            for(EpisodeEntity episode:episodes.selectList(new QueryWrapper<EpisodeEntity>()))
                byDrama.computeIfAbsent(episode.getDramaId(),k->new ArrayList<>()).add(episode);
            for(List<EpisodeEntity> list:byDrama.values())list.sort(Comparator.comparingInt(EpisodeEntity::getNumber));
        }
        for (DramaEntity drama : library) {
            Map<String, Object> item = new LinkedHashMap<>(); item.put("id", drama.getId()); item.put("title", drama.getTitle()); item.put("en", drama.getEn()); item.put("genre", drama.getGenre()); item.put("description", drama.getDescription()); item.put("image", drama.getImage()); item.put("rating", drama.getRating()); item.put("status", drama.getStatus()); item.put("color", drama.getColor()); item.put("tags", drama.getTags()); item.put("views", drama.getViews());
            item.put("sharedCatalog",com.shortdrama.config.SharedCatalogContext.enabled());item.put("published",publication.getOrDefault(drama.getId(),true));
            item.put("likeBase", drama.getLikeBase()); item.put("favoriteBase", drama.getFavoriteBase()); item.put("viewBase", drama.getViewBase());
            if(compact)item.put("episodeNumbers",numbers.getOrDefault(drama.getId(),Collections.emptyList()));
            else item.put("episodes",byDrama.getOrDefault(drama.getId(),Collections.emptyList()));
            result.add(item);
        }
        return R.data(result);
    }
    @GetMapping("/dramas/{dramaId}/episodes")
    public R dramaEpisodes(HttpSession session,@PathVariable int dramaId){
        access.requireAny(session,"library.view");
        if(!access.isAdmin(session)) return R.data(catalogAdmin.libraryEpisodes(dramaId));
        return R.data(episodes.selectList(new QueryWrapper<EpisodeEntity>().eq("drama_id",dramaId).orderByAsc("number")));
    }
    /** 返回所有可用题材与标签。 */
    @GetMapping("/tags") public R tags(@AuthenticationPrincipal OidcUser user, HttpSession session) { access.requireAny(session,"library.view","home.view","taxonomy.view"); return R.data(catalogAdmin.tags()); }
    /** 新增短剧。 */
    @PostMapping("/dramas") public R createDrama(@AuthenticationPrincipal OidcUser user, HttpSession session, @RequestBody DramaRequest request) { access.requireAny(session,"library.create"); DramaEntity value = request.entity(); return R.data(catalogAdmin.create(value, request.tags)); }
    /** Only the selected website's publication setting changes. */
    @PutMapping("/dramas/{id}/publication") public R publication(HttpSession session,@PathVariable int id,@RequestBody Publication request){access.requireAny(session,"library.publish");if(!com.shortdrama.config.SharedCatalogContext.enabled())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"共享片库尚未启用");if(request.published==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"请选择上架状态");sharedCatalog.published(id,request.published);return R.ok();}
    public static class Publication { public Boolean published; }
    /** 修改短剧资料和标签。 */
    @PutMapping("/dramas/{id}") public R updateDrama(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable int id, @RequestBody DramaRequest request) {
        access.requireAny(session,"library.edit");
        DramaEntity value = request.entity();
        // 未编辑播放量时不写入表单里的旧快照。旧客户端仍可显式设置播放量。
        if (request.originalViews != null && request.originalViews.equals(request.views)) value.setViews(null);
        catalogAdmin.update(id, value, request.tags);
        return R.ok();
    }
    /** 删除短剧及其关联数据。 */
    @DeleteMapping("/dramas/{id}") public R deleteDrama(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable int id) { access.requireAdmin(session); catalogAdmin.delete(id); return R.ok(); }
    /** 新增或修改剧集元数据；视频上传完成后也会更新同一条记录。 */
    @PutMapping("/dramas/{dramaId}/episodes/{number}") public R saveEpisode(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable int dramaId, @PathVariable int number, @RequestBody EpisodeRequest request) { access.requireAdmin(session); EpisodeEntity value = new EpisodeEntity(); value.setId(request.episodeId); value.setTitle(request.title); value.setVideoUrl(request.videoUrl); value.setSample(request.sample); catalogAdmin.saveEpisode(dramaId, number, value); return R.ok(); }
    /** 删除剧集及其播放进度。 */
    @DeleteMapping("/dramas/{dramaId}/episodes/{number}") public R deleteEpisode(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable int dramaId, @PathVariable int number,
            @RequestParam(required=false) Integer episodeId,@RequestParam(defaultValue="false") boolean shared) {
        access.requireAdmin(session);
        if(com.shortdrama.config.SharedCatalogContext.enabled() && (!shared || episodeId==null))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请刷新并确认所有共享站点的影响范围");
        catalogAdmin.deleteEpisode(dramaId,number,episodeId);
        return R.ok();
    }
    /** 用户列表与关键词搜索。 */
    @GetMapping("/users") public R users(@AuthenticationPrincipal OidcUser user, HttpSession session, @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "1") int page,@RequestParam(defaultValue = "20") int size) { access.requireAny(session,"users.view"); return R.data(users.list(q, status, page,size)); }
    /** 修改用户展示名或启用状态。 */
    @PutMapping("/users/{subject}") public R updateUser(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable String subject, @RequestBody UserRequest request) { if(!access.isAdmin(session)) {
            if(request.displayName!=null) access.requireAny(session,"users.rename");
            if(request.status!=null) access.requireAny(session,"users.status");
            if(request.displayName==null && request.status==null) access.requireAdmin(session);
        }
        users.update(subject,request.displayName,request.expectedDisplayName,request.status,request.expectedStatus); return R.ok(); }
    /** 管理员可查看游客及注册用户最近的本站行为，仍使用独立后台认证。 */
    private RevenueAccess activityAccess(HttpSession session) {
        access.requireAny(session,"users.activity");
        return RevenueAccess.forAdmin(access.isAdmin(session));
    }

    @GetMapping("/users/{subject}/activity") public R userActivity(HttpSession session,@PathVariable String subject){return R.data(users.activity(subject,activityAccess(session)));}
    /** 管理员分页读取完整行为历史。 */
    @GetMapping("/users/{subject}/activity-page") public R activityPage(HttpSession session,@PathVariable String subject,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return R.data(users.activityPage(subject,page,size,activityAccess(session)));}

    @GetMapping("/users/{subject}/consumption-page") public R consumptionPage(HttpSession session,@PathVariable String subject,@RequestParam(defaultValue="ALL") String type,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return R.data(users.consumptionPage(subject,type,page,size,activityAccess(session)));}
    /** 删除用户及收藏、播放进度。 */
    @DeleteMapping("/users/{subject}") public R deleteUser(@AuthenticationPrincipal OidcUser user, HttpSession session, @PathVariable String subject) { access.requireAdmin(session); users.delete(subject); return R.ok(); }
    /** 查询独立类型/标签字典及关联短剧数量。 */
    @GetMapping("/taxonomy") public R taxonomy(HttpSession session) { access.requireAny(session,"library.view","home.view","taxonomy.view"); return R.data(taxonomy.list()); }
    /** 添加题材或标签。 */
    @PostMapping("/taxonomy") public R createTaxonomy(HttpSession session, @RequestBody TaxonomyRequest request) { access.requireAny(session,"taxonomy.manage"); return R.data(taxonomy.create(request.kind, request.name)); }
    /** 重命名并同步关联短剧。 */
    @PutMapping("/taxonomy/{id}") public R renameTaxonomy(HttpSession session, @PathVariable long id, @RequestBody TaxonomyRequest request) { access.requireAny(session,"taxonomy.manage"); taxonomy.rename(id, request.name); return R.ok(); }
    /** 删除字典项及对应短剧关联。 */
    @DeleteMapping("/taxonomy/{id}") public R deleteTaxonomy(HttpSession session, @PathVariable long id) { access.requireAdmin(session); taxonomy.delete(id); return R.ok(); }
    /** 类型/标签字典请求体。 */
    public static class TaxonomyRequest { public String kind, name; }
    /** 单集上传原片到 R2 并排队生成 HLS；整剧页面逐集提交以避免整部文件同时占用请求内存。 */
    @PostMapping("/videos")
    public R upload(HttpSession session, @RequestParam int dramaId, @RequestParam int episodeNumber,
            @RequestParam String title, @RequestParam(defaultValue = "false") boolean replace,
            @RequestPart("file") MultipartFile file) {
        access.requireAdmin(session);
        return R.data(jobView(uploads.upload(dramaId, episodeNumber, title, replace, file,
            String.valueOf(session.getAttribute("NOVA_ADMIN_NAME")))));
    }
    /** 转码失败后重试，无需重复上传已经保存到 R2 的原片。 */
    @PostMapping("/jobs/{id}/retry")
    public R retry(HttpSession session, @PathVariable long id) { access.requireAdmin(session); uploads.retry(id); return R.ok(); }
    /** 查询转码任务当前状态。 */
    @GetMapping("/jobs")
    public R jobs(@AuthenticationPrincipal OidcUser user, HttpSession session) { access.requireAdmin(session); return R.data(jobs.selectList(new QueryWrapper<TranscodeJobEntity>().orderByDesc("id").last("LIMIT 500"))); }
    /** 转码任务完整历史分页，避免旧接口最新 500 条截断。 */
    @GetMapping("/jobs-page") public R jobsPage(HttpSession session,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size) {
        access.requireAdmin(session);com.shortdrama.service.Pagination.validate(page,size);
        long total=jobs.selectCount(null);page=com.shortdrama.service.Pagination.current(page,size,total);
        Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",size);
        out.put("items",jobs.selectList(new QueryWrapper<TranscodeJobEntity>().orderByDesc("id").last("LIMIT "+size+" OFFSET "+((page-1)*size))));return R.data(out);
    }
    /** 后台登录请求体。 */
    public static class Login { private String username; private String password; public String getUsername() { return username; } public void setUsername(String v) { username = v; } public String getPassword() { return password; } public void setPassword(String v) { password = v; } }
    /** 管理短剧请求体；tags 使用 JSON 数组。 */
    public static class DramaRequest {
        public String title, en, genre, description, image, rating, status, color;
        public Long views, originalViews, likeBase, favoriteBase, viewBase;
        public List<String> tags = new ArrayList<>();
        DramaEntity entity() {
            DramaEntity d = new DramaEntity();
            d.setTitle(title); d.setEn(en); d.setGenre(genre); d.setDescription(description);
            d.setImage(image); d.setRating(rating); d.setStatus(status); d.setColor(color);
            d.setViews(views); d.setLikeBase(likeBase); d.setFavoriteBase(favoriteBase); d.setViewBase(viewBase);
            return d;
        }
    }
    /** 剧集元数据请求体。 */
    public static class EpisodeRequest { public Integer episodeId; public String title, videoUrl; public Boolean sample = false; }
    /** 用户资料请求体。 */
    public static class UserRequest { public String displayName, expectedDisplayName, status, expectedStatus; }
    /** 返回任务确认及同步目标，前端可提示原片已经归入对应短剧文件夹。 */
    private Map<String, Object> jobView(TranscodeJobEntity job) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", job.getId()); m.put("status", job.getStatus()); m.put("progress", job.getProgress());
        if (job.getSourcePath() != null && job.getSourcePath().matches("r2:nova/series/[a-f0-9]{32}/original/[a-f0-9]{32}/.+")) {
            String[] parts = job.getSourcePath().substring(3).split("/"); m.put("seriesId", parts[2]); m.put("assetId", parts[4]);
        }
        return m;
    }
}
