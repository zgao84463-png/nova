package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.ImageAssetService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 图片素材库上传、选择及公共展示接口，管理操作验证管理员会话及 CSRF。 */
@RestController
public class ImageAssetController {
    private final AdminAccessService access;
    private final ImageAssetService images;
    public ImageAssetController(AdminAccessService access, ImageAssetService images) { this.access = access; this.images = images; }

    /** 管理员分页搜索已有图片。 */
    @GetMapping("/api/admin/images")
    public R list(HttpSession session, @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page) {
        access.requireAny(session,"library.create","library.edit","home.edit"); return R.data(images.list(q, page));
    }
    /** 本地图片经格式验证及重新编码后上传 R2，返回可直接绑定的图片地址。 */
    @PostMapping("/api/admin/images")
    public R upload(HttpSession session, @RequestPart("file") MultipartFile file) {
        access.requireAny(session,"library.create","library.edit","home.edit"); return R.data(images.upload(file));
    }
    /** 只删除未被使用的图片。 */
    @DeleteMapping("/api/admin/images/{id}")
    public R delete(HttpSession session, @PathVariable String id) { access.requireAdmin(session); images.delete(id); return R.ok(); }
    /** 公开读取索引中的图片，避免公开任意对象存储读取入口。 */
    @GetMapping("/api/images/{id}")
    public ResponseEntity<?> read(@PathVariable String id) { return images.read(id); }
}
