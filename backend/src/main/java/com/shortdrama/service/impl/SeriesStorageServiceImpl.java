package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminCatalogValidation;
import com.shortdrama.utils.VideoUploadValidation;

import com.shortdrama.service.*;
import static com.shortdrama.utils.SeriesStoragePaths.*;

import com.shortdrama.entity.DramaEntity;
import com.shortdrama.entity.TranscodeJobEntity;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** 整剧素材管理：独立 R2 目录、可重试上传、整批绑定片库及生成 HLS 任务。 */
@Service("seriesStorageService")
public class SeriesStorageServiceImpl implements SeriesStorageService {
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    private final VideoUploadService uploads;
    private final AdminCatalogService catalog;
    private final TransactionTemplate transaction;
    private final MediaActivity activity;
    public SeriesStorageServiceImpl(MediaActivity activity, JdbcTemplate jdbc, R2StorageService storage, VideoUploadService uploads,
            AdminCatalogService catalog, PlatformTransactionManager manager) {
        this.activity=activity;
        this.jdbc = jdbc; this.storage = storage; this.uploads = uploads; this.catalog = catalog;
        transaction = new TransactionTemplate(manager);
    }

    /** 分页返回短剧卡片，统计原片数、容量及转码状态，不扫描整个 R2 桶。 */
    @Override
    public Map<String,Object> list(String query,int page) {return list(query,page,24,"all");}
    /** 文件夹状态在数据库先筛选再分页，总数对应筛选后的完整记录。 */
    @Override
    public Map<String,Object> list(String query,int page,int size,String filter) {
        Pagination.validate(page,size);String q=AdminCatalogValidation.text(query,120,"搜索词",false);
        String where=" WHERE s.title LIKE ?";
        if("unbound".equals(filter))where+=" AND s.drama_id IS NULL";
        else if("processing".equals(filter))where+=" AND EXISTS (SELECT 1 FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND (a.status IN ('UPLOADING','DELETING') OR j.status IN ('QUEUED','PROCESSING','DELETING')))";
        else if("failed".equals(filter))where+=" AND EXISTS (SELECT 1 FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND (a.status IN ('FAILED','DELETE_FAILED') OR j.status IN ('FAILED','DELETE_FAILED')))";
        else if("published".equals(filter))where+=" AND EXISTS (SELECT 1 FROM nova_media_asset a JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND j.status='COMPLETED')";
        else if(!"all".equals(filter))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文件夹筛选无效");
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_series s"+where,Long.class,"%"+q+"%");
        int current=Pagination.current(page,size,total);
        List<Map<String,Object>> items=jdbc.queryForList(
            "SELECT s.id,s.title,s.image,s.description,s.drama_id AS dramaId,d.title AS dramaTitle,s.updated_at AS updatedAt," +
            "(SELECT COUNT(*) FROM nova_media_asset a WHERE a.series_id=s.id) AS assetCount," +
            "(SELECT COALESCE(SUM(a.size),0) FROM nova_media_asset a WHERE a.series_id=s.id AND a.status='READY') AS totalSize," +
            "(SELECT COUNT(*) FROM nova_media_asset a JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND j.status='COMPLETED') AS completedCount," +
            "(SELECT COUNT(*) FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND (a.status IN ('UPLOADING','DELETING') OR j.status IN ('QUEUED','PROCESSING','DELETING'))) AS activeCount," +
            "(SELECT COUNT(*) FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=s.id AND (a.status IN ('FAILED','DELETE_FAILED') OR j.status IN ('FAILED','DELETE_FAILED'))) AS failedCount " +
            "FROM nova_media_series s LEFT JOIN nova_drama d ON d.id=s.drama_id" + where + " ORDER BY s.updated_at DESC,s.id LIMIT ? OFFSET ?",
            "%"+q+"%",size,(current-1)*size);
        for(Map<String,Object> item:items)item.put("prefix",prefix((String)item.get("id")));
        Map<String,Object> out=new LinkedHashMap<>();out.put("items",items);out.put("page",current);out.put("size",size);out.put("total",total);return out;
    }

    /** 返回某部短剧的分集素材与最新任务状态，供可视化网格展示和预览。 */
    @Override
    public Map<String, Object> detail(String id) {
        Map<String, Object> series = requireSeries(id, false);
        List<Map<String, Object>> assets = jdbc.queryForList(
            "SELECT a.id,a.number,a.title,a.original_name AS originalName,a.source_key AS sourceKey,a.size,a.status AS uploadStatus," +
            "a.job_id AS jobId,COALESCE(j.status,a.status) AS status,COALESCE(j.progress,0) AS progress," +
            "COALESCE(j.error_message,a.error_message) AS errorMessage,j.output_path AS outputPath,j.episode_number AS episodeNumber " +
            "FROM nova_media_asset a LEFT JOIN nova_transcode_job j ON j.id=a.job_id WHERE a.series_id=? ORDER BY a.number,a.id", id);
        for (Map<String, Object> asset : assets) {
            String output = Objects.toString(asset.get("outputPath"), "");
            asset.put("previewKey", "COMPLETED".equals(asset.get("status")) && output.startsWith("r2:") ? output.substring(3) : asset.get("sourceKey"));
        }
        series.put("assets", assets); series.put("prefix", prefix(id)); return series;
    }

    /** 创建独立短剧文件夹；改名或改海报不改变目录路径。 */
    @Override
    public Map<String, Object> create(SeriesDraft draft) {
        validateDraft(draft);
        String id = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO nova_media_series(id,title,image,description) VALUES (?,?,?,?)", id, draft.title, draft.image, draft.description);
        return detail(id);
    }

    /** 更新文件夹展示资料，片库资料仍由片库管理页面维护。 */
    @Override
    public Map<String, Object> update(String id, SeriesDraft draft) {
        validateDraft(draft);
        transaction.execute(status -> { requireSeries(id, true); jdbc.update("UPDATE nova_media_series SET title=?,image=?,description=? WHERE id=?", draft.title, draft.image, draft.description, id); return null; });
        return detail(id);
    }

    /** 只删除空文件夹，不递归删除视频，避免误删已发布片源。 */
    @Override
    public void delete(String id) {
        transaction.execute(status -> {
            requireSeries(id, true);
            if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, id) > 0)
                conflict("文件夹内还有视频，请先处理未绑定素材；已绑定片源不能直接删除");
            jdbc.update("DELETE FROM nova_media_series WHERE id=?", id); return null;
        });
    }

    /** 并行批量上传返回轻量确认，整批结束后前端统一读取目录，避免重复查询全部分集。 */
    @Override
    public Map<String, Object> upload(String seriesId, String assetId, int number, String title, MultipartFile file, boolean compact) {
        return upload(seriesId, assetId, number, title, file, compact, "admin");
    }

    /** 绑定目录追加原片自动入队；未绑定目录保留原片，待管理员选择短剧后批量生成。 */
    @Override
    public Map<String, Object> upload(String seriesId, String assetId, int number, String title, MultipartFile file, boolean compact, String username) {
        validateId(assetId); String name = VideoUploadValidation.validateFile(file);
        if (number < 1 || number > 100000) bad("集数必须为 1～100000 的整数");
        String cleanTitle = AdminCatalogValidation.text(title, 160, "剧集标题", true);
        String safe = name.length() > 150 ? name.substring(name.length() - 150) : name;
        String key = prefix(seriesId) + "original/" + assetId + "/" + safe;
        boolean alreadySaved = transaction.execute(status -> {
            requireSeries(seriesId, true);
            List<Map<String, Object>> previous = jdbc.queryForList("SELECT * FROM nova_media_asset WHERE id=?", assetId);
            if (!previous.isEmpty()) {
                Map<String, Object> old = previous.get(0);
                if (Arrays.asList("DELETING", "DELETE_FAILED").contains(old.get("status"))) conflict("素材正在删除或删除未完成，不能重新上传");
                if (!seriesId.equals(old.get("series_id")) || number != ((Number)old.get("number")).intValue()
                        || !name.equals(old.get("original_name")) || file.getSize() != ((Number)old.get("size")).longValue())
                    conflict("素材 ID 与原上传记录不匹配，请重新选择文件");
                if ("READY".equals(old.get("status"))) return true;
                if ("UPLOADING".equals(old.get("status"))) conflict("这个视频正在上传，请等待上传结束");
                jdbc.update("UPDATE nova_media_asset SET status='UPLOADING',title=?,error_message=NULL WHERE id=?", cleanTitle, assetId);
            } else {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, seriesId) >= 500) bad("每部短剧最多保存 500 集原片");
                if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=? AND number=?", Integer.class, seriesId, number) > 0) conflict("该集原片已存在，请调整起始集数");
                jdbc.update("INSERT INTO nova_media_asset(id,series_id,number,title,original_name,source_key,size,status) VALUES (?,?,?,?,?,?,?,'UPLOADING')", assetId, seriesId, number, cleanTitle, name, key, file.getSize());
            }
            jdbc.update("UPDATE nova_media_series SET updated_at=CURRENT_TIMESTAMP WHERE id=?", seriesId); return false;
        });
        if (!alreadySaved) {
            try (MediaActivity.Scope heartbeat=activity.watch(()->jdbc.update(
                    "UPDATE nova_media_asset SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='UPLOADING'",assetId))) {
                uploads.uploadObjectToKey(file, key);
                jdbc.update("UPDATE nova_media_asset SET status='READY',error_message=NULL WHERE id=?", assetId);
            } catch (Exception e) {
                jdbc.update("UPDATE nova_media_asset SET status='FAILED',error_message='上传未完成，请重新提交该视频' WHERE id=?", assetId);
                throw e;
            }
        }
        String queueError = null;
        try {
            transaction.execute(status -> {
                Map<String, Object> folder = requireSeries(seriesId, true);
                Map<String, Object> asset = jdbc.queryForMap("SELECT * FROM nova_media_asset WHERE id=? AND series_id=?", assetId, seriesId);
                if (folder.get("dramaId") != null && asset.get("job_id") == null) {
                    uploads.ensureAssetIdle(seriesId, assetId);
                    VideoUploadService.Binding binding = new VideoUploadService.Binding();
                    binding.key = (String)asset.get("source_key"); binding.number = ((Number)asset.get("number")).intValue(); binding.title = (String)asset.get("title");
                    TranscodeJobEntity job = uploads.enqueue(((Number)folder.get("dramaId")).intValue(), Collections.singletonList(binding), false, username).get(0);
                    jdbc.update("UPDATE nova_media_asset SET job_id=?,error_message=NULL WHERE id=?", job.getId(), assetId);
                }
                return null;
            });
        } catch (ResponseStatusException failure) {
            // 原片已经保存：绑定冲突或存储校验失败不要求重传，更不自动覆盖已有播放地址。
            queueError = "原片已保存，自动生成 HLS 未入队：" + failure.getReason();
            jdbc.update("UPDATE nova_media_asset SET error_message=? WHERE id=? AND job_id IS NULL", queueError, assetId);
        }
        Map<String, Object> result = compact ? new LinkedHashMap<>() : detail(seriesId);
        if (compact) {
            result.put("id", assetId); result.put("uploadStatus", "READY");
            result.put("jobId", jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, assetId));
        }
        result.put("autoQueueError", queueError); return result;
    }

    /** 在同一事务中新建/绑定短剧并预留全部任务；任意冲突会回滚整批，不留下半部剧。 */
    @Override
    public Map<String, Object> bind(String id, BindRequest request, String username) {
        if (request == null || request.entries == null || request.entries.isEmpty() || request.entries.size() > 500) bad("请选择要生成的分集素材");
        Set<String> ids = new HashSet<>();
        for (Entry entry : request.entries) if (entry == null || !ids.add(entry.assetId)) bad("分集素材重复或无效");
        transaction.execute(status -> {
            Map<String, Object> series = requireSeries(id, true);
            List<VideoUploadService.Binding> bindings = new ArrayList<>();
            for (Entry entry : request.entries) {
                validateId(entry.assetId);
                List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM nova_media_asset WHERE series_id=? AND id=?", id, entry.assetId);
                if (rows.isEmpty()) bad("不能绑定其他短剧文件夹中的素材");
                Map<String, Object> asset = rows.get(0);
                uploads.ensureAssetIdle(id, entry.assetId);
                if (!"READY".equals(asset.get("status")) || asset.get("job_id") != null) conflict("部分素材尚未上传成功或已提交处理，请刷新列表");
                VideoUploadService.Binding binding = new VideoUploadService.Binding(); binding.key = (String)asset.get("source_key");
                binding.number = entry.number; binding.title = entry.title; bindings.add(binding);
            }
            Integer existing = series.get("dramaId") == null ? null : ((Number)series.get("dramaId")).intValue();
            int dramaId;
            if (request.dramaId != null && request.dramaId > 0) {
                if (existing != null && !existing.equals(request.dramaId)) conflict("此文件夹已经绑定其他短剧，请继续使用原短剧");
                dramaId = request.dramaId;
            } else {
                if (existing != null) conflict("此文件夹已有绑定短剧，无需再次创建");
                DramaEntity drama = new DramaEntity();
                drama.setTitle(request.title == null ? (String)series.get("title") : request.title);
                drama.setEn(request.en); drama.setGenre(request.genre); drama.setDescription((String)series.get("description"));
                drama.setImage(request.image == null ? (String)series.get("image") : request.image); drama.setStatus("新剧");
                dramaId = catalog.create(drama, request.tags).getId();
            }
            List<TranscodeJobEntity> jobs = uploads.enqueue(dramaId, bindings, request.replace, username);
            for (int i = 0; i < jobs.size(); i++) jdbc.update("UPDATE nova_media_asset SET job_id=? WHERE id=? AND series_id=?", jobs.get(i).getId(), request.entries.get(i).assetId, id);
            jdbc.update("UPDATE nova_media_series SET drama_id=?,updated_at=CURRENT_TIMESTAMP WHERE id=?", dramaId, id);
            return null;
        });
        return detail(id);
    }

    /** 删除精确的未绑定原片；上传中的素材、已生成任务的素材均保留以便播放或重试。 */
    @Override
    public void deleteAsset(String id, String assetId) {
        validateId(assetId);
        transaction.execute(status -> {
            requireSeries(id, true);
            List<Map<String, Object>> assets = jdbc.queryForList("SELECT * FROM nova_media_asset WHERE series_id=? AND id=?", id, assetId);
            if (assets.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "素材不存在");
            Map<String, Object> asset = assets.get(0);
            uploads.ensureAssetIdle(id, assetId);
            if (asset.get("job_id") != null || "UPLOADING".equals(asset.get("status"))) conflict("素材正在上传或已经绑定短剧，不能直接删除");
            String key = (String)asset.get("source_key");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE source_path=?", Integer.class, "r2:" + key) > 0) conflict("素材已被任务使用，不能删除");
            storage.delete(key); jdbc.update("DELETE FROM nova_media_asset WHERE id=?", assetId); return null;
        });
    }

    private Map<String, Object> requireSeries(String id, boolean lock) {
        validateId(id);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id,title,image,description,drama_id AS dramaId FROM nova_media_series WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧文件夹不存在");
        return rows.get(0);
    }
    
    
    
    
    
    /** 短剧文件夹展示资料。 */
    
    /** 整部素材生成剧集的请求，支持已有短剧或同时新建短剧。 */
    
    /** 指定文件夹内的一项素材与目标集数，服务端自行读取对象键。 */
    
}
