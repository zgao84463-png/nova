package com.shortdrama.config;

import com.shortdrama.service.VideoTranscodeService;
import java.util.Map;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** 单实例转码服务重启时恢复持久化队列；中断任务标记失败，允许管理员重试。 */
@Component
@ConditionalOnProperty(name = "app.job-recovery-enabled", havingValue = "true", matchIfMissing = true)
public class VideoJobRecovery {
    private final JdbcTemplate jdbc;
    private final VideoTranscodeService transcoder;
    public VideoJobRecovery(JdbcTemplate jdbc, VideoTranscodeService transcoder) { this.jdbc = jdbc; this.transcoder = transcoder; }
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        jdbc.update("UPDATE nova_media_asset SET status='DELETE_FAILED',error_message='服务重启中断删除，请重试批量删除' WHERE status='DELETING'");
        jdbc.update("UPDATE nova_transcode_job SET status='DELETE_FAILED',error_message='服务重启中断删除，请重试批量删除' WHERE status='DELETING'");
        jdbc.update("UPDATE nova_media_asset SET status='FAILED',error_message='服务重启中断上传，请重新提交该视频' WHERE status='UPLOADING'");
        jdbc.update("UPDATE nova_transcode_job SET status='FAILED',progress=0,error_message='服务重启中断任务，请检查原片后重试' WHERE status IN ('UPLOADING','PROCESSING')");
        for (Map<String, Object> job : jdbc.queryForList("SELECT id FROM nova_transcode_job WHERE status='QUEUED' ORDER BY id")) {
            long id = ((Number)job.get("id")).longValue();
            try { transcoder.transcode(id); }
            catch (Exception e) { jdbc.update("UPDATE nova_transcode_job SET status='FAILED',error_message='恢复转码队列失败，请重试' WHERE id=?", id); }
        }
    }
}
