package com.shortdrama.controller;
import com.shortdrama.utils.R2Keys;

import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.TranscodeJobEntity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** 游客和登录用户按支付权益访问已转码视频；通过任务 ID 查找服务端生成的安全文件路径。 */
@RestController
@RequestMapping("/api/media")
public class MediaController {
    private final TranscodeJobDao jobs;
    private final com.shortdrama.service.R2StorageService storage;
    private final com.shortdrama.service.AccountIdentityService identity;
    private final com.shortdrama.service.BillingService billing;
    private final com.shortdrama.service.AdminAccessService access;
    private final com.shortdrama.service.OperatorService operators;
    public MediaController(TranscodeJobDao jobs, com.shortdrama.service.AccountIdentityService identity, com.shortdrama.service.R2StorageService storage, com.shortdrama.service.BillingService billing,com.shortdrama.service.AdminAccessService access,com.shortdrama.service.OperatorService operators) { this.jobs = jobs; this.identity = identity; this.storage = storage; this.billing = billing;this.access=access;this.operators=operators; }
    private void requireWatch(TranscodeJobEntity job){
        org.springframework.web.context.request.ServletRequestAttributes a=(org.springframework.web.context.request.ServletRequestAttributes)org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        javax.servlet.http.HttpSession s=a==null?null:a.getRequest().getSession(false);
        if(s!=null&&(access.isAdmin(s)||operators.current(s)!=null))return;
        if(s!=null && s.getAttribute(com.shortdrama.service.StaffAccessService.ID)!=null) {
            try { access.requireAny(s,"library.preview"); return; }
            catch(ResponseStatusException denied) { /* A viewer can still use their own entitlement. */ }
        }
        billing.requireWatch(identity.subject(),job.getDramaId(),job.getEpisodeNumber());
    }
    /** 同源 HLS 读取，只允许访问该已完成任务目录内的清单与分片。 */
    @GetMapping("/{jobId}/hls/index.m3u8")
    public ResponseEntity<?> hls(@PathVariable long jobId,
            @RequestParam(required = false) String key, @RequestHeader(value = "Range", required = false) String range) {
        TranscodeJobEntity job = jobs.selectById(jobId);
        if (job == null || !"COMPLETED".equals(job.getStatus()) || job.getOutputPath() == null || !job.getOutputPath().startsWith("r2:"))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "HLS 视频不存在");
        String manifest = job.getOutputPath().substring(3);
        requireWatch(job);
        String prefix = manifest.substring(0, manifest.lastIndexOf('/') + 1);
        if (key == null) key = manifest;
        R2Keys.validateKey(key);
        if (!key.startsWith(prefix) || !key.substring(prefix.length()).matches("[a-zA-Z0-9_.-]+\\.(ts|m3u8)"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不能访问其他剧集的对象");
        return storage.serve(key, range, "/api/media/" + jobId + "/hls/index.m3u8?key=");
    }
    @GetMapping("/{jobId}")
    public ResponseEntity<Resource> video(@PathVariable long jobId) throws IOException {
        TranscodeJobEntity job = jobs.selectById(jobId);
        if (job == null || !"COMPLETED".equals(job.getStatus()) || job.getOutputPath() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频尚未转码完成");
        requireWatch(job);
        if (job.getOutputPath().startsWith("r2:"))
            return ResponseEntity.status(HttpStatus.FOUND).location(java.net.URI.create(storage.proxyPlayback() && job.getOutputPath().endsWith(".m3u8")
                ? "/api/media/" + jobId + "/hls/index.m3u8" : storage.publicUrl(job.getOutputPath().substring(3)))).build();
        Path path = java.nio.file.Paths.get(job.getOutputPath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频文件不存在");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp4")).contentLength(Files.size(path)).body(new FileSystemResource(path));
    }
}
