package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import static com.shortdrama.utils.VideoTranscodePaths.*;

import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.TranscodeJobEntity;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 异步将原片转成 H.264/AAC HLS；分片全部落入 R2 后才发布 m3u8 地址。 */
@Service("videoTranscodeService")
public class VideoTranscodeServiceImpl implements VideoTranscodeService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private static final Logger log = LoggerFactory.getLogger(VideoTranscodeServiceImpl.class);
    private final TranscodeJobDao jobs;
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    private final Path mediaRoot;
    private final HlsTranscoder encoder;
    private final HlsSegmentUploader segmentUploader;
    private final TransactionTemplate transaction;
    private final MediaActivity activity;
    public VideoTranscodeServiceImpl(MediaActivity activity, TranscodeJobDao jobs, JdbcTemplate jdbc, R2StorageService storage, Path mediaRoot,
            HlsTranscoder encoder, HlsSegmentUploader segmentUploader, PlatformTransactionManager manager) {
        this.activity=activity;
        this.jobs = jobs; this.jdbc = jdbc; this.storage = storage; this.mediaRoot = mediaRoot;
        this.encoder = encoder; this.segmentUploader = segmentUploader;
        transaction = new TransactionTemplate(manager);
    }
    /** 将任务放入后台线程，上传接口可立即返回任务 ID。 */
    @Override
    @Async("videoExecutor")
    public void transcode(Long jobId) {
        TranscodeJobEntity job = jobs.selectById(jobId);
        if (job == null || !"QUEUED".equals(job.getStatus())) return;
        // The immutable version path doubles as a fencing token. A late worker
        // can neither publish nor mark a retried job as failed.
        String prefix = hlsPrefix(job);
        String version = "r2:" + prefix + "index.m3u8";
        if (jdbc.update("UPDATE nova_transcode_job SET status='PROCESSING',progress=10,output_path=?,error_message=NULL WHERE id=? AND status='QUEUED'",
                version,jobId) != 1) return;
        Path work = null;
        String stage = "创建暂存目录";
        try (MediaActivity.Scope heartbeat=activity.watch(()->jdbc.update(
                "UPDATE nova_transcode_job SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='PROCESSING' AND output_path=?",jobId,version))) {
            work = Files.createTempDirectory(Files.createDirectories(com.shortdrama.config.SiteWorkspaceContext.directory(mediaRoot).resolve("transcoded")), "hls-" + jobId + "-");
            Path source;
            if (job.getSourcePath().startsWith("r2:")) {
                stage = "读取 R2 原片";
                source = work.resolve("source"); storage.download(job.getSourcePath().substring(3), source);
            } else source = Paths.get(job.getSourcePath());
            final int[] lastProgress = {10};
            java.util.function.IntConsumer progress = value -> {
                if (value > lastProgress[0]) {
                    if (jdbc.update("UPDATE nova_transcode_job SET progress=? WHERE id=? AND status='PROCESSING' AND output_path=?", value, jobId,version)!=1)
                        throw new IllegalStateException("转码任务已移交或中止");
                    lastProgress[0] = value;
                }
            };
            stage = "FFmpeg 处理";
            if (job.getEpisodeNumber() == 1) encoder.firstEpisode(source, work, progress);
            else encoder.transcode(source, work, progress);
            List<Path> segments = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(work, "*.ts")) { for (Path part : stream) segments.add(part); }
            stage = "上传 HLS 分片";
            segmentUploader.upload(prefix, segments, progress);
            // Upload child playlists after segments, then publish the master last.
            for (String child : Arrays.asList("mobile.m3u8","main.m3u8")) {
                if (Files.isRegularFile(work.resolve(child)))
                    storage.put(prefix+child, work.resolve(child), "application/vnd.apple.mpegurl");
            }
            // 清单最后上传，全部完成前继续使用旧片源。
            String key = prefix + "index.m3u8";
            stage = "发布 HLS 清单";
            String url = storage.put(key, work.resolve("index.m3u8"), "application/vnd.apple.mpegurl");
            stage = "保存播放地址";
            transaction.execute(status -> {
                jdbc.queryForList("SELECT id FROM nova_drama WHERE id=? FOR UPDATE", job.getDramaId());
                if(jdbc.queryForList("SELECT id FROM nova_transcode_job WHERE id=? AND status='PROCESSING' AND output_path=? FOR UPDATE",jobId,version).isEmpty())
                    throw new IllegalStateException("转码版本已失效，未发布");
                if(com.shortdrama.config.SharedCatalogContext.enabled()){
                    com.shortdrama.entity.EpisodeEntity episode=new com.shortdrama.entity.EpisodeEntity();episode.setTitle(job.getTitle());episode.setVideoUrl(url);episode.setSample(false);sharedCatalog.episode(job.getDramaId(),job.getEpisodeNumber(),episode);
                }else jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,?,?,?,0) ON DUPLICATE KEY UPDATE title=VALUES(title),video_url=VALUES(video_url),sample=0", job.getDramaId(), job.getEpisodeNumber(), job.getTitle(), url);
                jdbc.update("UPDATE nova_transcode_job SET status='COMPLETED',progress=100,output_path=?,error_message=NULL WHERE id=?", "r2:" + key, jobId);
                return null;
            });
        } catch (Exception e) {
            log.error("HLS 任务 "+jobId+" 失败，阶段="+stage,LogSanitizer.safeThrowable(e));
            String reason = e instanceof ResponseStatusException ? ((ResponseStatusException)e).getReason()
                : e instanceof IOException ? stage + "失败：请检查 FFmpeg 路径、暂存文件和磁盘权限"
                : e instanceof InterruptedException ? "转码被服务关闭中断，请重试"
                : e instanceof IllegalStateException ? e.getMessage() : "视频处理失败，请检查存储连接和原片";
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            jdbc.update("UPDATE nova_transcode_job SET status='FAILED',progress=0,error_message=? WHERE id=? AND status='PROCESSING' AND output_path=?", reason, jobId,version);
        } finally {
            if (work != null) try (Stream<Path> paths = Files.walk(work)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException cleanupError) {log.warn("转码暂存目录清理失败",cleanupError);} });
            } catch (IOException cleanupError) {log.warn("转码暂存目录清理失败",cleanupError);}
        }
    }

    /** 新整剧的原片和 HLS 共用一个目录；旧任务继续使用原有路径。版本目录防止覆盖旧片源。 */
    
}
