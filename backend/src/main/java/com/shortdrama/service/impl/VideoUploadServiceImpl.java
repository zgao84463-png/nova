package com.shortdrama.service.impl;
import com.shortdrama.utils.SeriesStoragePaths;
import com.shortdrama.utils.R2Keys;
import com.shortdrama.utils.AdminCatalogValidation;

import com.shortdrama.service.*;
import static com.shortdrama.utils.VideoUploadValidation.*;

import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.TranscodeJobEntity;
import java.nio.file.*;
import java.io.InputStream;
import java.io.IOException;
import java.io.File;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** 预留剧集上传任务，保存原片到 R2，提交异步 HLS 转码。 */
@Service("videoUploadService")
public class VideoUploadServiceImpl implements VideoUploadService {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(VideoUploadServiceImpl.class);
    private final TranscodeJobDao jobs;
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    private final VideoTranscodeService transcoder;
    private final Path mediaRoot;
    private final TransactionTemplate transaction;
    private final MediaActivity activity;
    public VideoUploadServiceImpl(MediaActivity activity, TranscodeJobDao jobs, JdbcTemplate jdbc, R2StorageService storage,
            VideoTranscodeService transcoder, Path mediaRoot, PlatformTransactionManager manager) {
        this.activity=activity;
        this.jobs = jobs; this.jdbc = jdbc; this.storage = storage; this.transcoder = transcoder;
        this.mediaRoot = mediaRoot; transaction = new TransactionTemplate(manager);
    }

    /** 单集上传自动归入已绑定的整剧目录；默认不替换已有片源或原片，同一集禁止同时上传。 */
    @Override
    public TranscodeJobEntity upload(int dramaId, int number, String title, boolean replace, MultipartFile file, String username) {
        if (number < 1 || number > 100000) bad("集数应为 1～100000 的整数");
        String cleanTitle = AdminCatalogValidation.text(title, 160, "剧集标题", true);
        String name = validateFile(file);
        UploadPlan plan = transaction.execute(status -> {
            // 与整剧绑定采用相同锁顺序：先文件夹，再短剧；网络上传不持有数据库事务。
            List<Map<String, Object>> folders = jdbc.queryForList("SELECT id FROM nova_media_series WHERE drama_id=? ORDER BY id FOR UPDATE", dramaId);
            lockDrama(dramaId); ensureAvailable(dramaId, number, replace);
            UploadPlan target = locateFolder(folders, dramaId, number);
            if (target.seriesId != null) {
                List<Map<String, Object>> existing = matchingAssets(target.seriesId, dramaId, number);
                if (!existing.isEmpty()) {
                    Map<String, Object> old = existing.get(0); target.assetId = (String)old.get("id");
                    if ("UPLOADING".equals(old.get("status"))) conflict("这集原片正在上传，请等待完成");
                    if (!replace && !"FAILED".equals(old.get("status"))) conflict("文件夹已有此集原片，请明确选择替换");
                    ensureAssetIdle(target.seriesId, target.assetId);
                    target.staged = "FAILED".equals(old.get("status"));
                } else {
                    if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, target.seriesId) >= 500) bad("每部短剧最多保存 500 集原片");
                    target.assetId = UUID.randomUUID().toString().replace("-", ""); target.staged = true;
                }
                target.slot = number;
                // 原片排序编号可能已映射到别的播放集数；为新素材选择空位，不覆盖其唯一编号。
                if (existing.isEmpty()) {
                    Set<Integer> occupied = new HashSet<>(jdbc.queryForList("SELECT number FROM nova_media_asset WHERE series_id=?", Integer.class, target.seriesId));
                    if (occupied.contains(target.slot)) { target.slot = 1; while (occupied.contains(target.slot)) target.slot++; }
                }
                String safe = name.length() > 150 ? name.substring(name.length() - 150) : name;
                // 每次替换使用新版本原片，上传失败时仍保留上一个文件及其任务关联。
                target.key = SeriesStoragePaths.prefix(target.seriesId) + "original/" + target.assetId + "/" + UUID.randomUUID().toString().replace("-", "") + "/" + safe;
            } else target.key = storage.newKey(name);
            TranscodeJobEntity value = new TranscodeJobEntity(); value.setDramaId(dramaId); value.setEpisodeNumber(number);
            value.setTitle(cleanTitle); value.setOriginalName(name); value.setSourcePath("r2:" + target.key);
            value.setStatus("UPLOADING"); value.setProgress(0); value.setCreatedBy(username); jobs.insert(value); target.job = value;
            if (target.seriesId != null) {
                if (target.staged) jdbc.update("INSERT INTO nova_media_asset(id,series_id,number,title,original_name,source_key,size,status,job_id) VALUES (?,?,?,?,?,?,?,'UPLOADING',?) ON DUPLICATE KEY UPDATE title=VALUES(title),original_name=VALUES(original_name),source_key=VALUES(source_key),size=VALUES(size),status='UPLOADING',job_id=VALUES(job_id),error_message=NULL",
                    target.assetId, target.seriesId, target.slot, cleanTitle, name, target.key, file.getSize(), value.getId());
                jdbc.update("UPDATE nova_media_series SET updated_at=CURRENT_TIMESTAMP WHERE id=?", target.seriesId);
            }
            return target;
        });
        TranscodeJobEntity job = plan.job;
        Path temp = null;
        try (MediaActivity.Scope heartbeat=activity.watch(()->{
            jdbc.update("UPDATE nova_transcode_job SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='UPLOADING'",job.getId());
            if(plan.staged)jdbc.update("UPDATE nova_media_asset SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND job_id=? AND status='UPLOADING'",plan.assetId,job.getId());
        })) {
            temp = Files.createTempFile(Files.createDirectories(com.shortdrama.config.SiteWorkspaceContext.directory(mediaRoot).resolve("original")), "r2-upload-", ".tmp");
            // Servlet 大文件通常可移动到工作目录，避免复制容器已暂存的视频。
            file.transferTo(temp.toAbsolutePath().toFile());
            storage.put(plan.key, temp, contentType(name));
            transaction.execute(status -> {
                syncFolderAsset(job, file.getSize());
                if(jdbc.update("UPDATE nova_transcode_job SET status='QUEUED',progress=5 WHERE id=? AND status='UPLOADING'", job.getId())!=1)
                    conflict("上传任务已失效，请刷新后重试");
                return null;
            });
            // 原片和文件夹索引提交后才启动转码，文件夹通过同一任务显示进度与 HLS 预览。
            submit(job.getId()); return jobs.selectById(job.getId());
        } catch (Exception e) {
            log.error("视频上传或提交转码任务失败",LogSanitizer.safeThrowable(e));
            jdbc.update("UPDATE nova_transcode_job SET status='FAILED',progress=0,error_message=? WHERE id=? AND status IN ('UPLOADING','QUEUED')", "原片上传或任务提交失败，请检查存储后重试", job.getId());
            if (plan.staged) jdbc.update("UPDATE nova_media_asset SET status='FAILED',error_message='原片上传未完成，请重新上传' WHERE id=? AND job_id=? AND status='UPLOADING'", plan.assetId, job.getId());
            if (e instanceof ResponseStatusException) throw (ResponseStatusException) e;
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "视频上传失败，请检查存储和转码服务",e);
        } finally { if (temp != null) try { Files.deleteIfExists(temp); } catch (Exception cleanupError) {log.warn("暂存视频清理失败",cleanupError);} }
    }

    /** 独立上传素材，随后可从对象管理页面加入剧集转码队列。 */
    @Override
    public Map<String, Object> uploadObject(MultipartFile file) {
        return uploadObjectToKey(file, storage.newKey(validateFile(file)));
    }

    /** 整剧素材上传到服务端分配的固定目录；前端不能指定任意对象路径。 */
    @Override
    public Map<String, Object> uploadObjectToKey(MultipartFile file, String key) {
        String name = validateFile(file); R2Keys.validateKey(key); Path temp = null;
        try {
            temp = Files.createTempFile(Files.createDirectories(com.shortdrama.config.SiteWorkspaceContext.directory(mediaRoot).resolve("original")), "r2-object-", ".tmp");
            file.transferTo(temp.toAbsolutePath().toFile());
            String url = storage.put(key, temp, contentType(name));
            Map<String, Object> result = new LinkedHashMap<>(); result.put("key", key); result.put("url", url); result.put("size", file.getSize()); return result;
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) {log.error("暂存上传文件失败",LogSanitizer.safeThrowable(e));throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "暂存上传文件失败",e);}
        finally { if (temp != null) try { Files.deleteIfExists(temp); } catch (Exception cleanupError) {log.warn("暂存视频清理失败",cleanupError);} }
    }

    /** 把升级前的本地已完成视频迁入 R2，并生成新的 HLS，不删除原有文件。 */
    @Override
    public List<TranscodeJobEntity> migrateLocal(String username) {
        List<TranscodeJobEntity> result = new ArrayList<>();
        for (TranscodeJobEntity old : jobs.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<TranscodeJobEntity>().eq("status", "COMPLETED").orderByDesc("id"))) {
            if (old.getOutputPath() == null || old.getOutputPath().startsWith("r2:")) continue;
            String current = jdbc.queryForList("SELECT video_url FROM nova_episode WHERE drama_id=? AND number=?", old.getDramaId(), old.getEpisodeNumber())
                .stream().map(row -> Objects.toString(row.get("video_url"), "")).findFirst().orElse("");
            if (!current.equals("/api/media/" + old.getId())) continue;
            try {
                Path path = Paths.get(old.getOutputPath()).toRealPath();
                if (!path.startsWith(com.shortdrama.config.SiteWorkspaceContext.directory(mediaRoot).toRealPath()) || !Files.isRegularFile(path)) bad("旧视频文件路径无效");
                final long size = Files.size(path);
                MultipartFile local = new MultipartFile() {
                    public String getName() { return "file"; }
                    public String getOriginalFilename() { return "local-" + old.getId() + ".mp4"; }
                    public String getContentType() { return "video/mp4"; }
                    public boolean isEmpty() { return size == 0; }
                    public long getSize() { return size; }
                    public byte[] getBytes() throws IOException { return Files.readAllBytes(path); }
                    public InputStream getInputStream() throws IOException { return Files.newInputStream(path); }
                    public void transferTo(File destination) throws IOException { Files.copy(path, destination.toPath(), StandardCopyOption.REPLACE_EXISTING); }
                };
                result.add(upload(old.getDramaId(), old.getEpisodeNumber(), old.getTitle(), true, local, username));
            } catch (IOException e) { throw new ResponseStatusException(HttpStatus.CONFLICT, "旧视频文件不存在，请检查本机媒体目录"); }
        }
        return result;
    }

    /** 已上传原片批量绑定到短剧；校验整批后原子预留任务，避免部分重复集数入队。 */
    @Override
    public List<TranscodeJobEntity> enqueue(int dramaId, List<Binding> entries, boolean replace, String username) {
        if (entries == null || entries.isEmpty() || entries.size() > 500) bad("请选择 1～500 个视频");
        Set<Integer> numbers = new HashSet<>();
        for (Binding entry : entries) {
            if (entry == null || entry.number < 1 || entry.number > 100000 || !numbers.add(entry.number)) bad("集数无效或重复");
            R2Keys.validateKey(entry.key);
            if (!isVideo(entry.key)) bad("只有原始视频可以加入 HLS 转码队列");
            entry.title = AdminCatalogValidation.text(entry.title, 160, "剧集标题", true); storage.head(entry.key);
        }
        List<TranscodeJobEntity> values = transaction.execute(status -> {
            lockDrama(dramaId); List<TranscodeJobEntity> result = new ArrayList<>();
            for (Binding entry : entries) ensureAvailable(dramaId, entry.number, replace);
            for (Binding entry : entries) {
                TranscodeJobEntity job = new TranscodeJobEntity(); job.setDramaId(dramaId); job.setEpisodeNumber(entry.number);
                job.setTitle(entry.title); job.setOriginalName(entry.key.substring(entry.key.lastIndexOf('/') + 1));
                job.setSourcePath("r2:" + entry.key); job.setStatus("QUEUED"); job.setProgress(5); job.setCreatedBy(username);
                jobs.insert(job); result.add(job);
            }
            return result;
        });
        // 整剧绑定还会更新素材关联；必须等外层事务提交后让异步线程读取任务。
        Runnable dispatch = () -> { for (TranscodeJobEntity job : values) submit(job.getId()); };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() { dispatch.run(); }
                });
        } else dispatch.run();
        return values;
    }

    /** 原片存在时才能重试；事务锁和条件更新防止重复提交。 */
    @Override
    public void retry(long id) {
        TranscodeJobEntity value = jobs.selectById(id);
        if (value == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在");
        if (!"FAILED".equals(value.getStatus()) || !value.getSourcePath().startsWith("r2:")) bad("只有 R2 失败任务可以重试");
        long size = storage.head(value.getSourcePath().substring(3)).contentLength();
        transaction.execute(status -> {
            // 恢复 R2 已保存但同步中断的单集素材；已经被更新的旧任务不得重新覆盖素材。
            syncFolderAsset(value, size);
            lockDrama(value.getDramaId()); ensureAvailable(value.getDramaId(), value.getEpisodeNumber(), true);
            if (jdbc.update("UPDATE nova_transcode_job SET status='QUEUED',progress=5,error_message=NULL WHERE id=? AND status='FAILED'", id) != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "任务状态已变化，请刷新");
            return null;
        }); submit(id);
    }
    private void submit(long id) {
        try { transcoder.transcode(id); }
        catch (Exception e) {log.error("提交转码队列失败，任务="+id,LogSanitizer.safeThrowable(e));jdbc.update("UPDATE nova_transcode_job SET status='FAILED',error_message='转码队列已满，请稍后重试' WHERE id=?", id); }
    }
    private void lockDrama(int id) {
        if (jdbc.queryForList("SELECT id FROM nova_drama WHERE id=? FOR UPDATE", id).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧不存在");
    }
    private void ensureAvailable(int id, int number, boolean replace) {
        Integer active = jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=? AND episode_number=? AND status IN ('UPLOADING','QUEUED','PROCESSING','DELETING','DELETE_FAILED')", Integer.class, id, number);
        if (active != null && active > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "第 " + number + " 集正在上传或转码");
        if (!replace && jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=? AND number=?", Integer.class, id, number) > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "第 " + number + " 集已存在，请明确选择替换");
    }
    /** 多个文件夹绑定同一短剧时，优先归入唯一包含目标集的文件夹，歧义时提示从目标文件夹上传。 */
    private UploadPlan locateFolder(List<Map<String, Object>> folders, int dramaId, int number) {
        UploadPlan plan = new UploadPlan();
        if (folders.size() == 1) plan.seriesId = (String)folders.get(0).get("id");
        else if (folders.size() > 1) {
            for (Map<String, Object> folder : folders) {
                String id = (String)folder.get("id");
                if (!matchingAssets(id, dramaId, number).isEmpty()) {
                    if (plan.seriesId != null) conflict("此集对应多个短剧文件夹，请从目标文件夹内上传");
                    plan.seriesId = id;
                }
            }
            if (plan.seriesId == null) conflict("此短剧绑定多个文件夹，请从目标文件夹内上传");
        }
        return plan;
    }
    /** 以实际绑定集数匹配，兼容整剧绑定时将第 1 个原片映射成第 10 集。 */
    private List<Map<String, Object>> matchingAssets(String seriesId, int dramaId, int number) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT a.* FROM nova_media_asset a JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=? AND j.drama_id=? AND j.episode_number=?", seriesId, dramaId, number);
        if (rows.size() > 1) conflict("文件夹内此集存在多项素材，请先整理对应关系");
        if (!rows.isEmpty()) return rows;
        return jdbc.queryForList("SELECT a.* FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=? AND a.number=? AND (j.id IS NULL OR j.episode_number=?)", seriesId, number, number);
    }
    /** 原片上传完成后原子更新素材关联；失败替换不改动已有成功素材。 */
    private void syncFolderAsset(TranscodeJobEntity job, long size) {
        String source = job.getSourcePath();
        if (source == null || !source.matches("r2:nova/series/[a-f0-9]{32}/original/[a-f0-9]{32}/.+")) return;
        String[] parts = source.substring(3).split("/"); String seriesId = parts[2], assetId = parts[4];
        List<Map<String, Object>> folders = jdbc.queryForList("SELECT id FROM nova_media_series WHERE id=? AND drama_id=? FOR UPDATE", seriesId, job.getDramaId());
        if (folders.isEmpty()) conflict("短剧文件夹绑定已变化，请刷新后重试");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT job_id FROM nova_media_asset WHERE id=? AND series_id=?", assetId, seriesId);
        if (rows.isEmpty()) conflict("分集素材已变化，请刷新后重试");
        Object current = rows.get(0).get("job_id");
        if (current != null && ((Number)current).longValue() > job.getId()) conflict("此集素材已被新任务更新，不能重试旧任务");
        jdbc.update("UPDATE nova_media_asset SET title=?,original_name=?,source_key=?,size=?,status='READY',job_id=?,error_message=NULL WHERE id=? AND series_id=?", job.getTitle(), job.getOriginalName(), source.substring(3), size, job.getId(), assetId, seriesId);
        jdbc.update("UPDATE nova_media_series SET updated_at=CURRENT_TIMESTAMP WHERE id=?", seriesId);
    }
    /** 正在补传或替换的原片不能被其他绑定或删除操作抢占。 */
    @Override
    public void ensureAssetIdle(String seriesId, String assetId) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=? AND id=? AND status IN ('DELETING','DELETE_FAILED')", Integer.class, seriesId, assetId) > 0) conflict("素材正在删除或删除未完成，请先完成删除");
        String prefix = "r2:" + SeriesStoragePaths.prefix(seriesId) + "original/" + assetId + "/%";
        if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE source_path LIKE ? AND status='UPLOADING'", Integer.class, prefix) > 0) conflict("这集原片正在上传，请等待完成");
    }
    /** 单集上传的事务占位信息；网络上传期间不持有数据库锁。 */
    private static class UploadPlan { TranscodeJobEntity job; String seriesId, assetId, key; int slot; boolean staged; }
    
    
    
    
    
    /** 对象存储原片与目标剧集的绑定参数。 */
    
}
