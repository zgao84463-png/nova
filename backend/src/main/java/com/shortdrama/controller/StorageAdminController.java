package com.shortdrama.controller;
import com.shortdrama.utils.R2Keys;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.List;
import javax.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** R2 文件管理接口；全部读写验证管理员会话，写请求沿用 CSRF 防护。 */
@RestController
@RequestMapping("/api/admin/storage")
public class StorageAdminController {
    private final AdminAccessService access;
    private final R2StorageService storage;
    private final VideoUploadService uploads;
    private final JdbcTemplate jdbc;
    public StorageAdminController(AdminAccessService access, R2StorageService storage, VideoUploadService uploads, JdbcTemplate jdbc) {
        this.access = access; this.storage = storage; this.uploads = uploads; this.jdbc = jdbc;
    }
    @GetMapping("/config") public R config(HttpSession session) { access.requireAdmin(session); return R.data(storage.settings()); }
    /** 管理员预览对象；CDN 模式重定向，代理模式使用同源读取。 */
    @GetMapping("/preview") public org.springframework.http.ResponseEntity<?> preview(HttpSession session, @RequestParam String key,
            @RequestHeader(value = "Range", required = false) String range) {
        access.requireAdmin(session); return storage.serve(key, range, "/api/admin/storage/preview?"+(com.shortdrama.config.SiteWorkspaceContext.enabled()?"workspace_site="+com.shortdrama.config.SiteWorkspaceContext.current()+"&":"")+"key=");
    }
    /** 为后端配置的前端来源添加 R2 GET/HEAD 跨域规则。 */
    @PostMapping("/cors") public R cors(HttpSession session) { access.requireAdmin(session); storage.configurePlaybackCors(); return R.ok(); }
    /** 迁移正在使用的本地片源，保持原片直至 R2 HLS 处理完成。 */
    @PostMapping("/migrate-local") public R migrate(HttpSession session) { access.requireAdmin(session); return R.data(uploads.migrateLocal(String.valueOf(session.getAttribute("NOVA_ADMIN_NAME")))); }
    @GetMapping("/objects") public R list(HttpSession session, @RequestParam(defaultValue = "") String prefix,
            @RequestParam(defaultValue = "") String token) { access.requireAdmin(session); return R.data(storage.list(prefix, token)); }
    /** 上传到对象存储，不创建剧集，支持后续选中原片进行批量绑定。 */
    @PostMapping("/objects") public R upload(HttpSession session, @RequestPart("file") MultipartFile file) {
        access.requireAdmin(session); return R.data(uploads.uploadObject(file));
    }
    /** 精确删除未使用的单个对象，不提供递归删除。 */
    @DeleteMapping("/objects") @Transactional
    public R delete(HttpSession session, @RequestParam String key) {
        access.requireAdmin(session); R2Keys.validateKey(key);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_image_asset WHERE object_key=?", Integer.class, key) > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "图片素材请在图片素材库中管理");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE source_key=?", Integer.class, key) > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "整剧素材请在对应短剧文件夹内管理");
        jdbc.queryForList("SELECT id FROM nova_drama ORDER BY id FOR UPDATE");
        String url = storage.publicUrl(key);
        String folder = key.contains("/") ? storage.publicUrl(key.substring(0, key.lastIndexOf('/') + 1)) : url;
        Integer refs = jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE video_url=? OR LEFT(video_url,?)=?", Integer.class, url, folder.length(), folder);
        Integer active = jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE source_path=? AND status IN ('UPLOADING','QUEUED','PROCESSING')", Integer.class, "r2:" + key);
        String[] parts = key.split("/");
        if (parts.length >= 5 && "nova".equals(parts[0]) && "hls".equals(parts[1]) && parts[2].matches("\\d+") && parts[3].matches("\\d+"))
            active += jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=? AND episode_number=? AND status IN ('UPLOADING','QUEUED','PROCESSING')", Integer.class, parts[2], parts[3]);
        if (parts.length >= 6 && "nova".equals(parts[0]) && "series".equals(parts[1]) && parts[2].matches("[a-f0-9]{32}") && "hls".equals(parts[3]) && parts[4].matches("\\d+"))
            active += jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE source_path LIKE ? AND episode_number=? AND status IN ('UPLOADING','QUEUED','PROCESSING')", Integer.class, "r2:nova/series/" + parts[2] + "/%", parts[4]);
        if ((refs != null && refs > 0) || (active != null && active > 0)) throw new ResponseStatusException(HttpStatus.CONFLICT, "文件正在被剧集或转码任务使用，不能删除");
        storage.head(key); storage.delete(key); return R.ok();
    }
    @PostMapping("/episodes") public R enqueue(HttpSession session, @RequestBody Batch request) {
        access.requireAdmin(session); return R.data(uploads.enqueue(request.dramaId, request.entries, request.replace, String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"))));
    }
    /** 一部短剧的多个原片与集数对应关系。 */
    public static class Batch { public int dramaId; public boolean replace; public List<VideoUploadService.Binding> entries; }
}
