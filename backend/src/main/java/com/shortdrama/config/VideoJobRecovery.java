package com.shortdrama.config;

import com.shortdrama.service.VideoTranscodeService;
import java.util.Map;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** 逐站恢复排队任务。仅回收心跳已超时的工作，避免另一个节点启动时打断正在处理的任务。 */
@Component
@ConditionalOnProperty(name = "app.job-recovery-enabled", havingValue = "true", matchIfMissing = true)
public class VideoJobRecovery {
    private final JdbcTemplate jdbc;
    private final VideoTranscodeService transcoder;
    public VideoJobRecovery(JdbcTemplate jdbc, VideoTranscodeService transcoder) { this.jdbc = jdbc; this.transcoder = transcoder; }
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){
            recoverStale();
            dispatchQueued();
        }
    }
    // SiteWorkspaceScheduling already invokes scheduled methods once per site.
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=120000,fixedDelay=300000)
    public void recoverStale(){
        String stale=" AND updated_at < CURRENT_TIMESTAMP - INTERVAL 30 MINUTE";
        jdbc.update("UPDATE nova_media_asset SET status='DELETE_FAILED',error_message='删除任务超时，请检查后重试' WHERE status='DELETING'"+stale);
        jdbc.update("UPDATE nova_transcode_job SET status='DELETE_FAILED',error_message='删除任务超时，请检查后重试' WHERE status='DELETING'"+stale);
        jdbc.update("UPDATE nova_media_asset SET status='FAILED',error_message='原片上传超时，请检查后重试' WHERE status='UPLOADING'"+stale);
        jdbc.update("UPDATE nova_transcode_job SET status='FAILED',progress=0,error_message='任务心跳超时，请检查原片后重试' WHERE status IN ('UPLOADING','PROCESSING')"+stale);
    }
    private void dispatchQueued(){
        for (Map<String, Object> job : jdbc.queryForList("SELECT id FROM nova_transcode_job WHERE status='QUEUED' ORDER BY id")) {
            long id = ((Number)job.get("id")).longValue();
            try { transcoder.transcode(id); }
            catch (Exception e) { jdbc.update("UPDATE nova_transcode_job SET status='FAILED',error_message='恢复转码队列失败，请重试' WHERE id=? AND status='QUEUED'", id); }
        }
    }
}
