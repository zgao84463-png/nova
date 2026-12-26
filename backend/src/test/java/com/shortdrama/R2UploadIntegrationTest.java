package com.shortdrama;
import com.shortdrama.utils.VideoTranscodePaths;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.R2StorageService;
import com.shortdrama.service.VideoTranscodeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 存储网络隔离，真实数据库事务回滚：验证权限、任务占位与关联删除保护。 */
@SpringBootTest(properties = {"app.google-client-id=", "app.google-client-secret=", "app.job-recovery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class R2UploadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean R2StorageService storage;
    @MockBean VideoTranscodeService transcode;

    private MockHttpSession admin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/admin/login").session(session).with(csrf()).contentType("application/json")
            .content("{\"username\":\"admin\",\"password\":\"123456\"}")).andExpect(status().isOk());
        return session;
    }
    private int drama(MockHttpSession session) throws Exception {
        String response = mvc.perform(post("/api/admin/dramas").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"R2上传事务测试\",\"tags\":[]}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data").path("id").asInt();
    }
    @Autowired com.shortdrama.dao.TranscodeJobDao jobs;
    @Autowired org.springframework.transaction.PlatformTransactionManager tx;
    @Autowired com.shortdrama.service.MediaActivity activity;
    private long mediaJob(int id,String status) {
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,status,created_by) "+
            "VALUES (?,1,'Test','fixture.mp4','r2:nova/fixture.mp4',?,'fixture')",id,status);
        return jdbc.queryForObject("SELECT MAX(id) FROM nova_transcode_job WHERE drama_id=?",Long.class,id);
    }
    @Test void recoverySkipsLiveWorkAndOnlyRecoversAbandonedJobs() throws Exception {
        long id=mediaJob(drama(admin()),"PROCESSING");
        com.shortdrama.config.VideoJobRecovery recovery=new com.shortdrama.config.VideoJobRecovery(jdbc,transcode);
        String query="SELECT status FROM nova_transcode_job WHERE id=?";
        recovery.recoverStale();
        assertEquals("PROCESSING",jdbc.queryForObject(query,String.class,id));
        String age="UPDATE nova_transcode_job SET updated_at=CURRENT_TIMESTAMP - INTERVAL 2 HOUR WHERE id=?";
        try(com.shortdrama.service.MediaActivity.Scope ignored=activity.watch(()->jdbc.update("UPDATE nova_transcode_job SET updated_at=CURRENT_TIMESTAMP WHERE id=?",id))){
            jdbc.update(age,id);
            activity.touch();
            recovery.recoverStale();
            assertEquals("PROCESSING",jdbc.queryForObject(query,String.class,id));
        }
        jdbc.update(age,id);
        activity.touch();
        recovery.recoverStale();
        assertEquals("FAILED",jdbc.queryForObject(query,String.class,id));
    }
    @Test void supersededTranscoderCannotPublishOrFailNewAttempt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        int dramaId=drama(admin());
        long id=mediaJob(dramaId,"QUEUED");
        com.shortdrama.service.HlsTranscoder encoder=mock(com.shortdrama.service.HlsTranscoder.class);
        com.shortdrama.service.HlsSegmentUploader uploader=mock(com.shortdrama.service.HlsSegmentUploader.class);
        com.shortdrama.service.impl.VideoTranscodeServiceImpl job=new com.shortdrama.service.impl.VideoTranscodeServiceImpl(
            activity,jobs,jdbc,storage,root,encoder,uploader,tx);
        when(storage.put(anyString(),any(),anyString())).thenAnswer(call->{
            jdbc.update("UPDATE nova_transcode_job SET output_path='r2:new-attempt' WHERE id=?",id);
            return "https://cdn.example/old/index.m3u8";
        });
        job.transcode(id);
        verify(storage).put(anyString(),any(),anyString());
        // Read the actual row, not MyBatis' transaction-local pre-claim value.
        java.util.Map<String,Object> row=jdbc.queryForMap("SELECT status,output_path FROM nova_transcode_job WHERE id=?",id);
        assertEquals("PROCESSING",row.get("status"));
        assertEquals("r2:new-attempt",row.get("output_path"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=? AND video_url LIKE '%/old/%'",Integer.class,dramaId));
    }
    @Test void storageRequiresAdminAndCsrf() throws Exception {
        mvc.perform(get("/api/admin/storage/objects")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/storage/config")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/storage/cors").session(admin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/storage/preview").param("key", "nova/a.mp4")).andExpect(status().isForbidden());
        mvc.perform(get("/api/media/999999999/hls/index.m3u8")).andExpect(status().isNotFound());
        verifyNoInteractions(storage);
    }
    @Test void uploadReservesEpisodeAndRejectsDuplicateJobs() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        when(storage.newKey(anyString())).thenReturn("nova/uploads/test/001.mp4");
        when(storage.put(anyString(), any(), anyString())).thenReturn("https://cdn.stvs.tech/nova/uploads/test/001.mp4");
        MockMultipartFile file = new MockMultipartFile("file", "001.mp4", "video/mp4", new byte[] {1,2,3});
        mvc.perform(multipart("/api/admin/videos").file(file).session(session).with(csrf())
            .param("dramaId", String.valueOf(id)).param("episodeNumber", "1").param("title", "第一集"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("QUEUED"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=?", Integer.class, id));
        mvc.perform(multipart("/api/admin/videos").file(file).session(session).with(csrf())
            .param("dramaId", String.valueOf(id)).param("episodeNumber", "1").param("title", "重复上传"))
            .andExpect(status().isConflict());
        verify(transcode, times(1)).transcode(anyLong());
        mvc.perform(delete("/api/admin/dramas/" + id).session(session).with(csrf())).andExpect(status().isConflict());
    }
    @Test void batchConflictDoesNotQueueAnyEpisode() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,2,'原集','https://example.com/old.mp4',0)", id);
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(12L).build());
        String body = "{\"dramaId\":" + id + ",\"entries\":[{\"number\":1,\"title\":\"第一集\",\"key\":\"nova/001.mp4\"},{\"number\":2,\"title\":\"第二集\",\"key\":\"nova/002.mp4\"}]}";
        mvc.perform(post("/api/admin/storage/episodes").session(session).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=?", Integer.class, id));
        verifyNoInteractions(transcode);
    }
    @Test void hlsPlaylistAndItsSegmentsCannotBeDeletedWhileBound() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        String base = "https://cdn.stvs.tech/nova/hls/test/";
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'HLS剧集',?,0)", id, base + "index.m3u8");
        when(storage.publicUrl("nova/hls/test/segment-00000.ts")).thenReturn(base + "segment-00000.ts");
        when(storage.publicUrl("nova/hls/test/")).thenReturn(base);
        mvc.perform(delete("/api/admin/storage/objects").param("key", "nova/hls/test/segment-00000.ts").session(session).with(csrf())).andExpect(status().isConflict());
        verify(storage, never()).delete(anyString());
        mvc.perform(get("/api/dramas/" + id + "/episodes/1/stream").with(oidcLogin()))
            .andExpect(jsonPath("$.data.type").value("application/vnd.apple.mpegurl"));
    }
    @Test void authenticatedHlsProxyIsBoundToOneEpisodeDirectory() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        String key = "nova/hls/" + id + "/1/version/index.m3u8";
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'HLS代理','https://example.com/index.m3u8',0)", id);
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,output_path,status,created_by) VALUES (?,1,'HLS代理','source.mp4','r2:nova/a.mp4',?,'COMPLETED','admin')", id, "r2:" + key);
        long job = jdbc.queryForObject("SELECT id FROM nova_transcode_job WHERE drama_id=?", Long.class, id);
        when(storage.serve(eq(key), isNull(), anyString())).thenAnswer(invocation -> org.springframework.http.ResponseEntity.ok().body("#EXTM3U"));
        mvc.perform(get("/api/media/" + job + "/hls/index.m3u8").with(oidcLogin())).andExpect(status().isOk()).andExpect(content().string("#EXTM3U"));
        mvc.perform(get("/api/media/" + job + "/hls/index.m3u8").param("key", "nova/hls/other/index.m3u8").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/media/" + job + "/hls/index.m3u8").param("key", key.replace("index.m3u8", "../secret.ts")).with(oidcLogin())).andExpect(status().isBadRequest());
        verify(storage, times(1)).serve(anyString(), any(), anyString());
    }

    private String series(MockHttpSession session) throws Exception {
        String result = mvc.perform(post("/api/admin/storage/series").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"整剧素材测试\",\"description\":\"一部短剧的独立目录\",\"image\":\"/posters/test.png\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(result).path("data").path("id").asText();
    }
    private void uploadAsset(MockHttpSession session, String series, String asset, int number) throws Exception {
        when(storage.put(anyString(), any(), anyString())).thenAnswer(invocation -> "https://cdn.stvs.tech/" + invocation.getArgument(0));
        mvc.perform(multipart("/api/admin/storage/series/" + series + "/assets/" + asset)
            .file(new MockMultipartFile("file", number + ".mp4", "video/mp4", new byte[] {1,2,3}))
            .session(session).with(csrf()).param("number", String.valueOf(number)).param("title", "第 " + number + " 集"))
            .andExpect(status().isOk());
    }

    private String boundFolder(MockHttpSession session, int dramaId) throws Exception {
        String id = series(session); jdbc.update("UPDATE nova_media_series SET drama_id=? WHERE id=?", dramaId, id); return id;
    }
    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void boundSeriesUploadsAutomaticallyQueueOnceAfterCommit() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        String asset = java.util.UUID.randomUUID().toString().replace("-", "");
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        try {
            uploadAsset(session, folder, asset, 1); uploadAsset(session, folder, asset, 1);
            long job = jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, asset);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=?", Integer.class, dramaId));
            assertEquals("QUEUED", jdbc.queryForObject("SELECT status FROM nova_transcode_job WHERE id=?", String.class, job));
            assertEquals("admin", jdbc.queryForObject("SELECT created_by FROM nova_transcode_job WHERE id=?", String.class, job));
            verify(transcode, times(1)).transcode(job); verify(storage, times(1)).put(anyString(), any(), anyString());
        } finally {
            jdbc.update("DELETE FROM nova_media_asset WHERE series_id=?", folder);
            jdbc.update("DELETE FROM nova_transcode_job WHERE drama_id=?", dramaId);
            jdbc.update("DELETE FROM nova_media_series WHERE id=?", folder);
            jdbc.update("DELETE FROM nova_drama WHERE id=?", dramaId);
        }
    }
    @Test void autoQueueConflictPreservesOriginalAndPublishedEpisode() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        String asset = "11111111111111111111111111111111";
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'旧片源','https://example.com/old/index.m3u8',0)", dramaId);
        uploadAsset(session, folder, asset, 1);
        mvc.perform(get("/api/admin/storage/series/" + folder).session(session))
            .andExpect(jsonPath("$.data.assets[0].uploadStatus").value("READY"))
            .andExpect(jsonPath("$.data.assets[0].errorMessage").value(org.hamcrest.Matchers.containsString("原片已保存")));
        assertNull(jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, asset));
        assertEquals("https://example.com/old/index.m3u8", jdbc.queryForObject("SELECT video_url FROM nova_episode WHERE drama_id=? AND number=1", String.class, dramaId));
        verifyNoInteractions(transcode); verify(storage, never()).delete(anyString());
    }
    private long single(MockHttpSession session, int dramaId, int number, boolean replace) throws Exception {
        String result = mvc.perform(multipart("/api/admin/videos").file(new MockMultipartFile("file", "single.mp4", "video/mp4", new byte[] {1,2,3}))
            .session(session).with(csrf()).param("dramaId", String.valueOf(dramaId)).param("episodeNumber", String.valueOf(number))
            .param("title", "补充第 " + number + " 集").param("replace", String.valueOf(replace)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(result).path("data").path("id").asLong();
    }
    @Test void singleEpisodeUploadJoinsBoundFolderAndSharesTranscodeState() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        long job = single(session, dramaId, 2, false);
        String key = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE series_id=?", String.class, folder);
        assertTrue(key.startsWith("nova/series/" + folder + "/original/"));
        assertEquals("r2:" + key, jdbc.queryForObject("SELECT source_path FROM nova_transcode_job WHERE id=?", String.class, job));
        assertEquals(job, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE series_id=?", Long.class, folder));
        mvc.perform(get("/api/admin/storage/series/" + folder).session(session)).andExpect(jsonPath("$.assets").doesNotExist())
            .andExpect(jsonPath("$.data.assets[0].uploadStatus").value("READY")).andExpect(jsonPath("$.data.assets[0].status").value("QUEUED"));
        com.shortdrama.entity.TranscodeJobEntity value = new com.shortdrama.entity.TranscodeJobEntity(); value.setSourcePath("r2:" + key); value.setDramaId(dramaId); value.setEpisodeNumber(2);
        assertTrue(VideoTranscodePaths.hlsPrefix(value).startsWith("nova/series/" + folder + "/hls/2/"));
        verify(storage, never()).newKey(anyString()); verify(transcode).transcode(job);
    }
    @Test void singleReplacementUpdatesOneAssetAndPreservesPublishedEpisodeUntilCompletion() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        long previous = single(session, dramaId, 1, false);
        jdbc.update("UPDATE nova_transcode_job SET status='COMPLETED' WHERE id=?", previous);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'旧片源','https://example.com/old/index.m3u8',0)", dramaId);
        String assetId = jdbc.queryForObject("SELECT id FROM nova_media_asset WHERE series_id=?", String.class, folder);
        String oldKey = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE id=?", String.class, assetId);
        long replacement = single(session, dramaId, 1, true);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
        assertEquals(replacement, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, assetId));
        assertNotEquals(oldKey, jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE id=?", String.class, assetId));
        assertEquals("https://example.com/old/index.m3u8", jdbc.queryForObject("SELECT video_url FROM nova_episode WHERE drama_id=? AND number=1", String.class, dramaId));
        verify(storage, never()).delete(anyString());
    }
    @Test void failedReplacementKeepsOldAssetAndAcknowledgedOriginalCanBeRecoveredByRetry() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        long original = single(session, dramaId, 1, false); jdbc.update("UPDATE nova_transcode_job SET status='COMPLETED' WHERE id=?", original);
        String oldKey = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE series_id=?", String.class, folder);
        when(storage.put(anyString(), any(), anyString())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, "上传失败"));
        mvc.perform(multipart("/api/admin/videos").file(new MockMultipartFile("file", "replacement.mp4", "video/mp4", new byte[] {1,2,3})).session(session).with(csrf())
            .param("dramaId", String.valueOf(dramaId)).param("episodeNumber", "1").param("title", "替换片源").param("replace", "true")).andExpect(status().isBadGateway());
        assertEquals(oldKey, jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE series_id=?", String.class, folder));
        assertEquals(original, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE series_id=?", Long.class, folder));
        long failed = jdbc.queryForObject("SELECT MAX(id) FROM nova_transcode_job WHERE drama_id=?", Long.class, dramaId);
        // 模拟 R2 原片实际已保存，只是上传响应丢失；重试补全文件夹索引后再提交任务。
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        mvc.perform(post("/api/admin/jobs/" + failed + "/retry").session(session).with(csrf())).andExpect(status().isOk());
        assertEquals(failed, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE series_id=?", Long.class, folder));
        assertEquals("READY", jdbc.queryForObject("SELECT status FROM nova_media_asset WHERE series_id=?", String.class, folder));
    }
    @Test void failedNewSingleUploadCanBeUploadedAgainWithoutDuplicateAsset() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = boundFolder(session, dramaId);
        when(storage.put(anyString(), any(), anyString())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, "上传失败"));
        mvc.perform(multipart("/api/admin/videos").file(new MockMultipartFile("file", "single.mp4", "video/mp4", new byte[] {1,2,3})).session(session).with(csrf())
            .param("dramaId", String.valueOf(dramaId)).param("episodeNumber", "1").param("title", "首次补集")).andExpect(status().isBadGateway());
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM nova_media_asset WHERE series_id=?", String.class, folder));
        doReturn("https://example.com/single.mp4").when(storage).put(anyString(), any(), anyString());
        long retried = single(session, dramaId, 1, false);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
        assertEquals(retried, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE series_id=?", Long.class, folder));
    }
    @Test void singleUploadHonorsMappedEpisodeNumber() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = series(session), asset = "11111111111111111111111111111111";
        uploadAsset(session, folder, asset, 1);
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        mvc.perform(post("/api/admin/storage/series/" + folder + "/bind").session(session).with(csrf()).contentType("application/json")
            .content("{\"dramaId\":" + dramaId + ",\"entries\":[{\"assetId\":\"" + asset + "\",\"number\":10,\"title\":\"第10集\"}]}" )).andExpect(status().isOk());
        jdbc.update("UPDATE nova_transcode_job SET status='COMPLETED' WHERE drama_id=?", dramaId);
        long replacement = single(session, dramaId, 10, true);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
        assertEquals(1, jdbc.queryForObject("SELECT number FROM nova_media_asset WHERE id=?", Integer.class, asset));
        assertEquals(replacement, jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, asset));
        jdbc.update("UPDATE nova_transcode_job SET status='COMPLETED' WHERE id=?", replacement);
        single(session, dramaId, 1, false); // 原片编号 1 已映射到第10集，新第1集选择空排序位。
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
    }
    @Test void ambiguousBoundFoldersAreRejectedInsteadOfMisplacingNewEpisode() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); boundFolder(session, dramaId); boundFolder(session, dramaId);
        mvc.perform(multipart("/api/admin/videos").file(new MockMultipartFile("file", "single.mp4", "video/mp4", new byte[] {1,2,3})).session(session).with(csrf())
            .param("dramaId", String.valueOf(dramaId)).param("episodeNumber", "2").param("title", "新分集")).andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=?", Integer.class, dramaId));
        verify(storage, never()).put(anyString(), any(), anyString());
    }
    @Test void pendingSingleReplacementPreventsDeletingOrBindingTheOldUnboundAsset() throws Exception {
        MockHttpSession session = admin(); int dramaId = drama(session); String folder = series(session), asset = "11111111111111111111111111111111";
        uploadAsset(session, folder, asset, 1);
        jdbc.update("UPDATE nova_media_series SET drama_id=? WHERE id=?", dramaId, folder);
        doAnswer(call -> {
            mvc.perform(delete("/api/admin/storage/series/" + folder + "/assets/" + asset).session(session).with(csrf())).andExpect(status().isConflict());
            mvc.perform(post("/api/admin/storage/series/" + folder + "/bind").session(session).with(csrf()).contentType("application/json")
                .content("{\"dramaId\":" + dramaId + ",\"entries\":[{\"assetId\":\"" + asset + "\",\"number\":5,\"title\":\"重新绑定\"}]}" )).andExpect(status().isConflict());
            return "https://example.com/new.mp4";
        }).when(storage).put(anyString(), any(), anyString());
        single(session, dramaId, 1, true);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
    }
    @Test void seriesLibraryRequiresAdminCsrfAndValidIdentifiers() throws Exception {
        mvc.perform(get("/api/admin/storage/series")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/storage/series").session(admin()).contentType("application/json").content("{\"title\":\"无CSRF\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/storage/series/not-a-safe-id").session(admin())).andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/storage/series").session(admin()).with(csrf()).contentType("application/json").content("{\"title\":\"安全测试\",\"image\":\"javascript:alert(1)\"}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(storage);
    }
    @Test void wholeSeriesUploadsUseOneRootAndRetriesDoNotDuplicateObjects() throws Exception {
        MockHttpSession session = admin(); String id = series(session);
        String one = "11111111111111111111111111111111", two = "22222222222222222222222222222222";
        uploadAsset(session, id, one, 1); uploadAsset(session, id, two, 2); uploadAsset(session, id, one, 1);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, id));
        for (String key : jdbc.queryForList("SELECT source_key FROM nova_media_asset WHERE series_id=?", String.class, id)) assertTrue(key.startsWith("nova/series/" + id + "/original/"));
        verify(storage, times(2)).put(anyString(), any(), anyString());
        mvc.perform(multipart("/api/admin/storage/series/" + id + "/assets/33333333333333333333333333333333")
            .file(new MockMultipartFile("file", "1.mp4", "video/mp4", new byte[] {1})).session(session).with(csrf()).param("number", "1").param("title", "重复"))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/admin/storage/series").session(session).param("q", "整剧素材测试"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].assetCount").value(2));
        verifyNoInteractions(transcode);
    }

    @Test void compactUploadAcknowledgesOnlyItsOwnAssetAndRetriesRemainIdempotent() throws Exception {
        MockHttpSession session = admin(); String series = series(session), asset = "33333333333333333333333333333333";
        when(storage.put(anyString(), any(), anyString())).thenAnswer(call -> "https://cdn.stvs.tech/" + call.getArgument(0));
        for (int i = 0; i < 2; i++) mvc.perform(multipart("/api/admin/storage/series/" + series + "/assets/" + asset)
            .file(new MockMultipartFile("file", "1.mp4", "video/mp4", new byte[] {1, 2, 3})).session(session).with(csrf())
            .param("number", "1").param("title", "第一集").param("compact", "true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(asset))
            .andExpect(jsonPath("$.data.uploadStatus").value("READY")).andExpect(jsonPath("$.data.assets").doesNotExist());
        verify(storage, times(1)).put(anyString(), any(), anyString());
        mvc.perform(get("/api/admin/storage/series/" + series).session(session)).andExpect(jsonPath("$.data.assets.length()").value(1));
    }
    @Test void bindingCreatesDramaAndQueuesAllEpisodesAtomically() throws Exception {
        MockHttpSession session = admin(); String id = series(session);
        String one = "11111111111111111111111111111111", two = "22222222222222222222222222222222";
        uploadAsset(session, id, one, 1); uploadAsset(session, id, two, 2);
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        String body = "{\"title\":\"生成整部短剧\",\"genre\":\"都市\",\"tags\":[\"甜宠\"],\"entries\":[{\"assetId\":\""+one+"\",\"number\":1,\"title\":\"第一集\"},{\"assetId\":\""+two+"\",\"number\":2,\"title\":\"第二集\"}]}";
        mvc.perform(post("/api/admin/storage/series/" + id + "/bind").session(session).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.assets[0].status").value("QUEUED"));
        int dramaId = jdbc.queryForObject("SELECT drama_id FROM nova_media_series WHERE id=?", Integer.class, id);
        assertEquals("/posters/test.png", jdbc.queryForObject("SELECT image FROM nova_drama WHERE id=?", String.class, dramaId));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=? AND status='QUEUED'", Integer.class, dramaId));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=? AND job_id IS NOT NULL", Integer.class, id));
        mvc.perform(post("/api/admin/storage/series/" + id + "/bind").session(session).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        mvc.perform(delete("/api/admin/storage/series/" + id + "/assets/" + one).session(session).with(csrf())).andExpect(status().isConflict());
        // 测试事务最终回滚：异步转码必须等外层事务真正提交才能开始。
        verifyNoInteractions(transcode);
    }
    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void invalidBatchRollsBackNewDramaAndAssetBinding() throws Exception {
        MockHttpSession session = admin(); String id = series(session);
        String one = java.util.UUID.randomUUID().toString().replace("-", ""), two = java.util.UUID.randomUUID().toString().replace("-", "");
        try {
        uploadAsset(session, id, one, 1); uploadAsset(session, id, two, 2);
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(3L).build());
        int count = jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama", Integer.class);
        String body = "{\"title\":\"回滚测试-" + id + "\",\"entries\":[{\"assetId\":\""+one+"\",\"number\":1,\"title\":\"第一集\"},{\"assetId\":\""+two+"\",\"number\":1,\"title\":\"重复集数\"}]}";
        mvc.perform(post("/api/admin/storage/series/" + id + "/bind").session(session).with(csrf()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        assertEquals(count, jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=? AND job_id IS NOT NULL", Integer.class, id));
        assertNull(jdbc.queryForObject("SELECT drama_id FROM nova_media_series WHERE id=?", Integer.class, id));
        verifyNoInteractions(transcode);
        } finally {
            jdbc.update("DELETE FROM nova_media_asset WHERE series_id=?", id);
            jdbc.update("DELETE FROM nova_media_series WHERE id=?", id);
            jdbc.update("DELETE FROM nova_drama WHERE title=?", "回滚测试-" + id);
        }
    }
    @Test void assetsCannotBeBoundAcrossSeriesAndCannotBeDeletedViaGenericObjectApi() throws Exception {
        MockHttpSession session = admin(); String id = series(session), other = series(session);
        String asset = "11111111111111111111111111111111"; uploadAsset(session, id, asset, 1);
        String body = "{\"entries\":[{\"assetId\":\""+asset+"\",\"number\":1,\"title\":\"第一集\"}]}";
        mvc.perform(post("/api/admin/storage/series/" + other + "/bind").session(session).with(csrf()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        String key = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE id=?", String.class, asset);
        mvc.perform(delete("/api/admin/storage/objects").session(session).with(csrf()).param("key", key)).andExpect(status().isConflict());
        mvc.perform(delete("/api/admin/storage/series/" + id).session(session).with(csrf())).andExpect(status().isConflict());
        mvc.perform(delete("/api/admin/storage/series/" + id + "/assets/" + asset).session(session).with(csrf())).andExpect(status().isOk());
        verify(storage).delete(key);
        mvc.perform(delete("/api/admin/storage/series/" + id).session(session).with(csrf())).andExpect(status().isOk());
    }
    @Test void failedSeriesUploadCanRetryWithoutCreatingAnotherAsset() throws Exception {
        MockHttpSession session = admin(); String id = series(session), asset = "11111111111111111111111111111111";
        when(storage.put(anyString(), any(), anyString()))
            .thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, "模拟网络中断"))
            .thenReturn("https://cdn.stvs.tech/test.mp4");
        MockMultipartFile file = new MockMultipartFile("file", "1.mp4", "video/mp4", new byte[] {1,2,3});
        mvc.perform(multipart("/api/admin/storage/series/" + id + "/assets/" + asset).file(file).session(session).with(csrf()).param("number", "1").param("title", "原标题"))
            .andExpect(status().isBadGateway());
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM nova_media_asset WHERE id=?", String.class, asset));
        mvc.perform(multipart("/api/admin/storage/series/" + id + "/assets/" + asset).file(file).session(session).with(csrf()).param("number", "1").param("title", "重试后标题"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.assets[0].uploadStatus").value("READY")).andExpect(jsonPath("$.data.assets[0].title").value("重试后标题"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, id));
        verify(storage, times(2)).put(anyString(), any(), anyString());
    }
    @Test void newSeriesHlsPathsContinueToUseAuthenticatedProxy() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        String root = "nova/series/11111111111111111111111111111111/hls/1/version/";
        String url = "https://cdn.stvs.tech/" + root + "index.m3u8";
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,output_path,status,created_by) VALUES (?,1,'目录代理','source.mp4','r2:nova/source.mp4',?,'COMPLETED','admin')", id, "r2:" + root + "index.m3u8");
        long job = jdbc.queryForObject("SELECT id FROM nova_transcode_job WHERE drama_id=?", Long.class, id);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'第一集',?,0)", id, url);
        when(storage.proxyPlayback()).thenReturn(true);
        when(storage.publicUrl(anyString())).thenAnswer(invocation -> "https://cdn.stvs.tech/" + invocation.getArgument(0));
        mvc.perform(get("/api/dramas/" + id + "/episodes/1/stream").with(oidcLogin())).andExpect(status().isOk()).andExpect(jsonPath("$.data.url").value("/api/media/" + job + "/hls/index.m3u8"));
        com.shortdrama.entity.TranscodeJobEntity value = new com.shortdrama.entity.TranscodeJobEntity();
        value.setDramaId(id); value.setEpisodeNumber(1); value.setSourcePath("r2:nova/series/11111111111111111111111111111111/original/file/1.mp4");
        assertTrue(VideoTranscodePaths.hlsPrefix(value).startsWith("nova/series/11111111111111111111111111111111/hls/1/"));
    }
    @Test void cdnStreamReturnsPublicAddressAfterEntitlementCheck() throws Exception {
        MockHttpSession session = admin(); int id = drama(session);
        String url = "https://cdn.stvs.tech/nova/series/test/hls/1/index.m3u8";
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'CDN直连',?,0)", id, url);
        when(storage.proxyPlayback()).thenReturn(false);
        mvc.perform(get("/api/dramas/" + id + "/episodes/1/stream").with(oidcLogin()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.url").value(url))
            .andExpect(jsonPath("$.data.type").value("application/vnd.apple.mpegurl"));
        verify(storage, never()).serve(anyString(), any(), anyString());
    }
}
