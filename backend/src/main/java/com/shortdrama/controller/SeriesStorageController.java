package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.SeriesStorageService;
import com.shortdrama.service.SeriesBatchService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 整剧对象存储管理接口：全部操作要求独立管理员会话，写操作受 CSRF 保护。 */
@RestController
@RequestMapping("/api/admin/storage/series")
public class SeriesStorageController {
    private final AdminAccessService access;
    private final SeriesStorageService series;
    private final SeriesBatchService batches;
    public SeriesStorageController(AdminAccessService access, SeriesStorageService series, SeriesBatchService batches) { this.access = access; this.series = series; this.batches = batches; }
    /** 按素材批量重新生成 HLS，逐项返回任务及失败原因。 */
    @PostMapping("/{id}/assets/batch-retry") public R retryBatch(HttpSession session, @PathVariable String id, @RequestBody SeriesBatchService.BatchRequest request) {
        access.requireAdmin(session); return R.data(batches.retry(id, request, String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"))));
    }
    /** 管理员确认后批量下架并删除所选分集及其云端文件。 */
    @PostMapping("/{id}/assets/batch-delete") public R deleteBatch(HttpSession session, @PathVariable String id, @RequestBody SeriesBatchService.BatchRequest request) {
        access.requireAdmin(session); return R.data(batches.delete(id, request));
    }
    /** 分页浏览可视化短剧文件夹。 */
    @GetMapping public R list(HttpSession session, @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="all") String filter) { access.requireAdmin(session); return R.data(series.list(q,page,size,filter)); }
    /** 新建一部短剧的素材目录。 */
    @PostMapping public R create(HttpSession session, @RequestBody SeriesStorageService.SeriesDraft draft) { access.requireAdmin(session); return R.data(series.create(draft)); }
    /** 浏览该部短剧所有分集。 */
    @GetMapping("/{id}") public R detail(HttpSession session, @PathVariable String id) { access.requireAdmin(session); return R.data(series.detail(id)); }
    /** 修改名称、海报及简介。 */
    @PutMapping("/{id}") public R update(HttpSession session, @PathVariable String id, @RequestBody SeriesStorageService.SeriesDraft draft) { access.requireAdmin(session); return R.data(series.update(id, draft)); }
    /** 删除空文件夹。 */
    @DeleteMapping("/{id}") public R delete(HttpSession session, @PathVariable String id) { access.requireAdmin(session); series.delete(id); return R.ok(); }
    /** 在同一个短剧目录下逐集上传，固定素材 ID 支持失败后重试。 */
    @PostMapping("/{id}/assets/{assetId}") public R upload(HttpSession session, @PathVariable String id, @PathVariable String assetId,
            @RequestParam int number, @RequestParam String title, @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean compact) {
        access.requireAdmin(session); return R.data(series.upload(id, assetId, number, title, file, compact, String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"))));
    }
    /** 只移除未绑定的素材及对应 R2 原片。 */
    @DeleteMapping("/{id}/assets/{assetId}") public R remove(HttpSession session, @PathVariable String id, @PathVariable String assetId) { access.requireAdmin(session); series.deleteAsset(id, assetId); return R.ok(); }
    /** 原子生成整批剧集任务，允许同时创建片库中的新短剧。 */
    @PostMapping("/{id}/bind") public R bind(HttpSession session, @PathVariable String id, @RequestBody SeriesStorageService.BindRequest request) { access.requireAdmin(session); return R.data(series.bind(id, request, String.valueOf(session.getAttribute("NOVA_ADMIN_NAME")))); }
}
