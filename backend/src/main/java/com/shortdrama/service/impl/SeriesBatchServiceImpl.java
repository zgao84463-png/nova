package com.shortdrama.service.impl;
import com.shortdrama.utils.SeriesStoragePaths;

import com.shortdrama.service.*;

import java.net.URI;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** 分集批量处理：逐项返回结果；删除使用持久化占位，云端清理失败可以再次提交。 */
@Service("seriesBatchService")
public class SeriesBatchServiceImpl implements SeriesBatchService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    private final VideoUploadService uploads;
    private final TransactionTemplate transaction;
    private final MediaActivity activity;
    public SeriesBatchServiceImpl(MediaActivity activity, JdbcTemplate jdbc, R2StorageService storage, VideoUploadService uploads, PlatformTransactionManager manager) {
        this.activity=activity;
        this.jdbc = jdbc; this.storage = storage; this.uploads = uploads; transaction = new TransactionTemplate(manager);
    }

    /** 创建新的 HLS 版本，不覆盖正在处理的任务；成功发布前继续使用旧片源。 */
    @Override
    public Map<String, Object> retry(String seriesId, BatchRequest request, String username) {
        return batch(seriesId, request, assetId -> transaction.execute(status -> {
            Map<String, Object> folder = folder(seriesId);
            Map<String, Object> asset = asset(seriesId, assetId);
            if (!"READY".equals(asset.get("status"))) conflict("原片未上传完成或正在删除，不能重新转码");
            uploads.ensureAssetIdle(seriesId, assetId);
            Integer dramaId = folder.get("drama_id") == null ? null : ((Number)folder.get("drama_id")).intValue();
            int number = ((Number)asset.get("number")).intValue();
            if (asset.get("job_id") != null) {
                Map<String, Object> job = jdbc.queryForMap("SELECT * FROM nova_transcode_job WHERE id=?", asset.get("job_id"));
                if (!Arrays.asList("FAILED", "COMPLETED").contains(job.get("status"))) conflict("任务正在排队或处理，请等待结束");
                if (!Objects.equals("r2:" + asset.get("source_key"), job.get("source_path"))) conflict("素材关联已变化，请刷新后重试");
                dramaId = ((Number)job.get("drama_id")).intValue(); number = ((Number)job.get("episode_number")).intValue();
            }
            if (dramaId == null) conflict("请先绑定短剧，再提交转码");
            VideoUploadService.Binding binding = new VideoUploadService.Binding();
            binding.key = (String)asset.get("source_key"); binding.number = number; binding.title = (String)asset.get("title");
            Long jobId = uploads.enqueue(dramaId, Collections.singletonList(binding), true, username).get(0).getId();
            jdbc.update("UPDATE nova_media_asset SET job_id=?,error_message=NULL WHERE id=?", jobId, assetId);
            jdbc.update("UPDATE nova_media_series SET updated_at=CURRENT_TIMESTAMP WHERE id=?", seriesId);
            return jobId;
        }));
    }

    /** 删除已确认的分集：先下架并占位，再清理准确目录，最后移除索引；不影响其他分集或付费记录。 */
    @Override
    public Map<String, Object> delete(String seriesId, BatchRequest request) {
        return batch(seriesId, request, assetId -> {
            DeletePlan plan = transaction.execute(status -> reserveDelete(seriesId, assetId));
            try (MediaActivity.Scope heartbeat=activity.watch(()->{
                jdbc.update("UPDATE nova_media_asset SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='DELETING'",assetId);
                jdbc.update("UPDATE nova_transcode_job SET updated_at=CURRENT_TIMESTAMP WHERE source_path LIKE ? AND status='DELETING'","r2:"+plan.originalPrefix+"%");
            })) {
                for (String output : plan.outputs) storage.deletePrefix(output);
                storage.deletePrefix(plan.originalPrefix);
                transaction.execute(status -> {
                    folder(seriesId);
                    jdbc.update("DELETE FROM nova_media_asset WHERE id=? AND series_id=? AND status='DELETING'", assetId, seriesId);
                    jdbc.update("DELETE FROM nova_transcode_job WHERE source_path LIKE ? AND status='DELETING'", "r2:" + plan.originalPrefix + "%");
                    jdbc.update("UPDATE nova_media_series SET updated_at=CURRENT_TIMESTAMP WHERE id=?", seriesId); return null;
                });
                return null;
            } catch (Exception failure) {
                transaction.execute(status -> {
                    folder(seriesId);
                    jdbc.update("UPDATE nova_media_asset SET status='DELETE_FAILED',error_message='云端删除未完成，请再次选择此项批量删除' WHERE id=? AND status='DELETING'", assetId);
                    jdbc.update("UPDATE nova_transcode_job SET status='DELETE_FAILED',error_message='云端删除未完成，请重试批量删除' WHERE source_path LIKE ? AND status='DELETING'", "r2:" + plan.originalPrefix + "%"); return null;
                });
                throw failure;
            }
        });
    }

    private DeletePlan reserveDelete(String seriesId, String assetId) {
        Map<String, Object> folder = folder(seriesId); Map<String, Object> asset = asset(seriesId, assetId);
        if (Arrays.asList("UPLOADING", "DELETING").contains(asset.get("status"))) conflict("素材正在上传或删除，请等待结束");
        if(com.shortdrama.config.SharedCatalogContext.enabled()) conflict("该素材可能供多个网站播放；共享片库启用后不支持在本站批量删除片源");
        DeletePlan plan = new DeletePlan(); plan.originalPrefix = SeriesStoragePaths.prefix(seriesId) + "original/" + assetId + "/";
        if (!Objects.toString(asset.get("source_key"), "").startsWith(plan.originalPrefix)) conflict("原片目录与素材不匹配，不能删除");
        List<Map<String, Object>> jobs = jdbc.queryForList("SELECT * FROM nova_transcode_job WHERE source_path LIKE ? ORDER BY drama_id,id", "r2:" + plan.originalPrefix + "%");
        if (asset.get("job_id") != null && jobs.stream().noneMatch(job -> Objects.equals(job.get("id"), asset.get("job_id")))) conflict("素材任务关联不匹配，不能删除");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE id<>? AND source_key LIKE ?", Integer.class, assetId, plan.originalPrefix + "%") > 0) conflict("原片被其他素材引用，不能删除");
        for (Map<String, Object> job : jobs) {
            if (folder.get("drama_id") != null && !Objects.equals(folder.get("drama_id"), job.get("drama_id"))) conflict("原片被其他短剧任务使用，不能删除");
            jdbc.queryForList("SELECT id FROM nova_drama WHERE id=? FOR UPDATE", job.get("drama_id"));
            if (Arrays.asList("UPLOADING", "QUEUED", "PROCESSING", "DELETING").contains(job.get("status"))) conflict("这集仍有上传、转码或删除任务，请等待结束");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=? AND episode_number=? AND source_path NOT LIKE ? AND status IN ('UPLOADING','QUEUED','PROCESSING','DELETING','DELETE_FAILED')", Integer.class, job.get("drama_id"), job.get("episode_number"), "r2:" + plan.originalPrefix + "%") > 0) conflict("同集数存在其他处理任务，不能删除");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE id<>? AND job_id=?", Integer.class, assetId, job.get("id")) > 0) conflict("任务被其他素材引用，不能删除");
            String output = Objects.toString(job.get("output_path"), "");
            if (output.startsWith("r2:")) {
                String key = output.substring(3);
                String allowed = SeriesStoragePaths.prefix(seriesId) + "hls/" + job.get("episode_number") + "/";
                if (!key.matches(java.util.regex.Pattern.quote(allowed) + "[a-f0-9-]{32,36}/index\\.m3u8")) conflict("HLS 目录与素材不匹配，不能删除");
                if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE output_path=? AND source_path NOT LIKE ?", Integer.class, output, "r2:" + plan.originalPrefix + "%") > 0) conflict("HLS 被其他任务引用，不能删除");
                plan.outputs.add(key.substring(0, key.lastIndexOf('/') + 1));
                // 只下架确实指向此版本的剧集；已被其他素材替换的播放地址保持不变。
                for (Map<String, Object> episode : jdbc.queryForList("SELECT id,drama_id,number,video_url FROM nova_episode WHERE video_url LIKE ?", "%" + key)) {
                    if (!pointsTo(Objects.toString(episode.get("video_url"), ""), key)) continue;
                    if (!Objects.equals(episode.get("drama_id"), job.get("drama_id")) || !Objects.equals(episode.get("number"), job.get("episode_number"))) conflict("HLS 被其他剧集引用，不能删除");
                    plan.episodes.add(episode);
                }
            }
        }
        // 兼容管理员手动填写的原片播放地址，防止删除原片后仍留下可见的失效剧集。
        for (Map<String, Object> episode : jdbc.queryForList("SELECT id,drama_id,number,video_url FROM nova_episode WHERE video_url LIKE ?", "%/" + plan.originalPrefix + "%")) {
            String path;
            try { path = URI.create(Objects.toString(episode.get("video_url"), "")).getPath(); }
            catch (IllegalArgumentException invalid) { continue; }
            if (path == null || !path.startsWith("/" + plan.originalPrefix)) continue;
            boolean own = jobs.stream().anyMatch(job -> Objects.equals(job.get("drama_id"), episode.get("drama_id")) && Objects.equals(job.get("episode_number"), episode.get("number")));
            if (jobs.isEmpty()) own = Objects.equals(folder.get("drama_id"), episode.get("drama_id")) && Objects.equals(asset.get("number"), episode.get("number"));
            if (!own) conflict("原片被其他剧集引用，不能删除");
            plan.episodes.add(episode);
        }
        for (Map<String, Object> episode : plan.episodes) jdbc.update("DELETE FROM nova_episode WHERE id=? AND video_url=?", episode.get("id"), episode.get("video_url"));
        jdbc.update("UPDATE nova_media_asset SET status='DELETING',error_message=NULL WHERE id=?", assetId);
        jdbc.update("UPDATE nova_transcode_job SET status='DELETING',error_message=NULL WHERE source_path LIKE ?", "r2:" + plan.originalPrefix + "%");
        return plan;
    }

    private static boolean pointsTo(String url, String key) {
        try { String prefix=com.shortdrama.config.SiteWorkspaceContext.primary()?"/":"/sites/"+com.shortdrama.config.SiteWorkspaceContext.current()+"/";return (prefix + key).equals(URI.create(url).getPath()); } catch (IllegalArgumentException e) { return false; }
    }

    /** 全部标识先校验归属，后逐项处理；返回部分成功，不将云端操作伪装成可回滚事务。 */
    private Map<String, Object> batch(String seriesId, BatchRequest request, Operation operation) {
        SeriesStoragePaths.prefix(seriesId);
        if (request == null || request.assetIds == null || request.assetIds.isEmpty() || request.assetIds.size() > 500) bad("请选择 1～500 项素材");
        LinkedHashSet<String> ids = new LinkedHashSet<>(request.assetIds);
        if (ids.size() != request.assetIds.size()) bad("素材选择重复");
        for (String id : ids) {
            if (id == null || !id.matches("[a-f0-9]{32}")) bad("素材标识无效");
            List<String> owners = jdbc.queryForList("SELECT series_id FROM nova_media_asset WHERE id=?", String.class, id);
            if (!owners.isEmpty() && !seriesId.equals(owners.get(0))) bad("不能操作其他文件夹的素材");
        }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_series WHERE id=?", Integer.class, seriesId) == 0) bad("短剧文件夹不存在");
        List<Map<String, Object>> results = new ArrayList<>(); int succeeded = 0;
        for (String id : ids) {
            Map<String, Object> result = new LinkedHashMap<>(); result.put("assetId", id);
            try { result.put("jobId", operation.run(id)); result.put("success", true); succeeded++; }
            catch (Exception failure) {
                result.put("success", false);
                result.put("message", failure instanceof ResponseStatusException ? ((ResponseStatusException)failure).getReason() : "处理未完成，请刷新后重试");
            }
            results.add(result);
        }
        Map<String, Object> response = new LinkedHashMap<>(); response.put("succeeded", succeeded); response.put("failed", ids.size() - succeeded); response.put("results", results); return response;
    }
    private Map<String, Object> folder(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM nova_media_series WHERE id=? FOR UPDATE", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧文件夹不存在"); return rows.get(0);
    }
    private Map<String, Object> asset(String seriesId, String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM nova_media_asset WHERE series_id=? AND id=?", seriesId, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "素材不存在或已删除"); return rows.get(0);
    }
    private static void conflict(String message) { throw new ResponseStatusException(HttpStatus.CONFLICT, message); }
    private static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private interface Operation { Object run(String id) throws Exception; }
    private static class DeletePlan { String originalPrefix; Set<String> outputs = new LinkedHashSet<>(); List<Map<String, Object>> episodes = new ArrayList<>(); }
    /** 客户端只传所选素材标识，所有对象路径和播放集数由数据库读取。 */
    
}
