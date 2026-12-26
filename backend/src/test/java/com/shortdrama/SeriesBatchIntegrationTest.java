package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.R2StorageService;
import com.shortdrama.service.VideoTranscodeService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 隔离云存储并回滚数据库，验证批量处理的归属、忙碌保护、片源替换和删除失败重试。 */
@SpringBootTest(properties = {"app.google-client-id=", "app.google-client-secret=", "app.job-recovery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class SeriesBatchIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean R2StorageService storage;
    @MockBean VideoTranscodeService transcode;
    private String uuid() { return UUID.randomUUID().toString().replace("-", ""); }
    private MockHttpSession admin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/admin/login").session(session).with(csrf()).contentType("application/json").content("{\"username\":\"admin\",\"password\":\"123456\"}")).andExpect(status().isOk()); return session;
    }
    private int drama(MockHttpSession session) throws Exception {
        String response = mvc.perform(post("/api/admin/dramas").session(session).with(csrf()).contentType("application/json").content("{\"title\":\"批量处理测试\",\"tags\":[]}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data").path("id").asInt();
    }
    private String folder(int dramaId) {
        String id = uuid(); jdbc.update("INSERT INTO nova_media_series(id,title,image,description,drama_id) VALUES (?,'批量素材','','',?)", id, dramaId); return id;
    }
    private String asset(String folder, int number) {
        String id = uuid(), key = "nova/series/" + folder + "/original/" + id + "/" + number + ".mp4";
        jdbc.update("INSERT INTO nova_media_asset(id,series_id,number,title,original_name,source_key,size,status) VALUES (?,?,?,'测试集','video.mp4',?,123,'READY')", id, folder, number, key); return id;
    }
    private long job(String assetId, int dramaId, int number, String state, String output) {
        String key = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE id=?", String.class, assetId);
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,output_path,status,created_by) VALUES (?,?,'测试集','video.mp4',?,?,?,'admin')", dramaId, number, "r2:" + key, output, state);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM nova_transcode_job WHERE source_path=?", Long.class, "r2:" + key);
        jdbc.update("UPDATE nova_media_asset SET job_id=? WHERE id=?", id, assetId); return id;
    }
    private String body(String... ids) throws Exception { return json.writeValueAsString(Collections.singletonMap("assetIds", Arrays.asList(ids))); }
    private String path(String folder, String action) { return "/api/admin/storage/series/" + folder + "/assets/batch-" + action; }
    @Test void requiresAdminAndCsrfAndRejectsCrossFolderOrDuplicateIds() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String one = folder(drama), two = folder(drama), asset = asset(one, 1);
        mvc.perform(post(path(one, "retry")).with(csrf()).contentType("application/json").content(body(asset))).andExpect(status().isForbidden());
        mvc.perform(post(path(one, "delete")).session(session).contentType("application/json").content(body(asset))).andExpect(status().isForbidden());
        mvc.perform(post(path(two, "delete")).session(session).with(csrf()).contentType("application/json").content(body(asset))).andExpect(status().isBadRequest());
        mvc.perform(post(path(one, "retry")).session(session).with(csrf()).contentType("application/json").content(body(asset, asset))).andExpect(status().isBadRequest());
        verifyNoInteractions(storage, transcode);
    }
    @Test void retriesFailedAndCompletedButSkipsProcessingPreservingActualEpisodeMapping() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String folder = folder(drama);
        String failed = asset(folder, 1), completed = asset(folder, 2), busy = asset(folder, 3);
        long oldFailed = job(failed, drama, 10, "FAILED", null);
        job(completed, drama, 20, "COMPLETED", null); job(busy, drama, 30, "PROCESSING", null);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,20,'已发布','https://example.com/old/index.m3u8',0)", drama);
        when(storage.head(anyString())).thenReturn(HeadObjectResponse.builder().contentLength(123L).build());
        mvc.perform(post(path(folder, "retry")).session(session).with(csrf()).contentType("application/json").content(body(failed, completed, busy)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.succeeded").value(2)).andExpect(jsonPath("$.data.failed").value(1));
        long current = jdbc.queryForObject("SELECT job_id FROM nova_media_asset WHERE id=?", Long.class, failed);
        assertNotEquals(oldFailed, current);
        assertEquals(10, jdbc.queryForObject("SELECT episode_number FROM nova_transcode_job WHERE id=?", Integer.class, current));
        assertEquals("https://example.com/old/index.m3u8", jdbc.queryForObject("SELECT video_url FROM nova_episode WHERE drama_id=? AND number=20", String.class, drama));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=? AND status='QUEUED'", Integer.class, drama));
        // 外层测试事务未提交，因此异步任务不能提前开始。
        verifyNoInteractions(transcode); verify(storage, never()).deletePrefix(anyString());
    }
    @Test void deletesFailedAndCompletedIncludingRecordedHlsButProtectsProcessingAndPaymentHistory() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String folder = folder(drama);
        String failed = asset(folder, 1), completed = asset(folder, 2), busy = asset(folder, 3);
        job(failed, drama, 1, "FAILED", null);
        String output = "nova/series/" + folder + "/hls/2/" + uuid() + "/index.m3u8";
        job(completed, drama, 2, "COMPLETED", "r2:" + output); job(busy, drama, 3, "PROCESSING", null);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,2,'已发布',?,0)", drama, "https://cdn.stvs.tech/" + output);
        jdbc.update("INSERT INTO nova_episode_unlock(subject,drama_id,episode_number,coins_spent,created_at) VALUES ('batch-test',?,2,30,NOW())", drama);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(failed, completed, busy)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.succeeded").value(2)).andExpect(jsonPath("$.data.failed").value(1));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE series_id=?", Integer.class, folder));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=?", Integer.class, drama));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=?", Integer.class, drama));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode_unlock WHERE subject='batch-test' AND drama_id=?", Integer.class, drama));
        verify(storage).deletePrefix(output.substring(0, output.lastIndexOf('/') + 1));
        verify(storage, never()).deletePrefix("nova/series/" + folder + "/original/" + busy + "/");
    }
    @Test void deleteFailureRemainsVisibleAndCanRetryWithoutRequeueingVideo() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String folder = folder(drama), asset = asset(folder, 1);
        long job = job(asset, drama, 1, "FAILED", null);
        String prefix = "nova/series/" + folder + "/original/" + asset + "/";
        doThrow(new IllegalStateException("模拟存储中断")).doNothing().when(storage).deletePrefix(prefix);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(asset)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.failed").value(1));
        assertEquals("DELETE_FAILED", jdbc.queryForObject("SELECT status FROM nova_media_asset WHERE id=?", String.class, asset));
        assertEquals("DELETE_FAILED", jdbc.queryForObject("SELECT status FROM nova_transcode_job WHERE id=?", String.class, job));
        mvc.perform(post(path(folder, "retry")).session(session).with(csrf()).contentType("application/json").content(body(asset)))
            .andExpect(jsonPath("$.data.failed").value(1));
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(asset)))
            .andExpect(jsonPath("$.data.succeeded").value(1));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_asset WHERE id=?", Integer.class, asset));
        verifyNoInteractions(transcode);
    }
    @Test void deletingOldVersionDoesNotRemoveNewerEpisodeAndSharedOutputIsProtected() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String folder = folder(drama), old = asset(folder, 1);
        String output = "nova/series/" + folder + "/hls/1/" + uuid() + "/index.m3u8";
        job(old, drama, 1, "COMPLETED", "r2:" + output);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'新片源','https://cdn.example.com/new/index.m3u8',0)", drama);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(old))).andExpect(jsonPath("$.data.succeeded").value(1));
        assertEquals("https://cdn.example.com/new/index.m3u8", jdbc.queryForObject("SELECT video_url FROM nova_episode WHERE drama_id=? AND number=1", String.class, drama));
        String shared = asset(folder, 2); String sharedOutput = "nova/series/" + folder + "/hls/2/" + uuid() + "/index.m3u8";
        job(shared, drama, 2, "COMPLETED", "r2:" + sharedOutput);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,3,'引用同片源',?,0)", drama, "https://cdn.stvs.tech/" + sharedOutput);
        clearInvocations(storage);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(shared))).andExpect(jsonPath("$.data.failed").value(1));
        verifyNoInteractions(storage);
        assertEquals("READY", jdbc.queryForObject("SELECT status FROM nova_media_asset WHERE id=?", String.class, shared));
    }
    @Test void directMp4PlaybackIsRemovedOnlyForItsOwnEpisode() throws Exception {
        MockHttpSession session = admin(); int drama = drama(session); String folder = folder(drama), asset = asset(folder, 1);
        String key = jdbc.queryForObject("SELECT source_key FROM nova_media_asset WHERE id=?", String.class, asset);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,2,'其他集引用',?,0)", drama, "https://cdn.stvs.tech/" + key);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(asset))).andExpect(jsonPath("$.data.failed").value(1));
        verifyNoInteractions(storage);
        jdbc.update("UPDATE nova_episode SET number=1 WHERE drama_id=?", drama);
        mvc.perform(post(path(folder, "delete")).session(session).with(csrf()).contentType("application/json").content(body(asset))).andExpect(jsonPath("$.data.succeeded").value(1));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=?", Integer.class, drama));
    }
}
