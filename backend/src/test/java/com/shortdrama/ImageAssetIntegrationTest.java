package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.R2StorageService;
import com.shortdrama.service.VideoTranscodeService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实数据库回滚、R2 网络隔离：验证安全图片上传、复用、游客海报及引用删除保护。 */
@SpringBootTest(properties = {"app.google-client-id=", "app.google-client-secret=", "app.job-recovery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class ImageAssetIntegrationTest {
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
    private byte[] png() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(120, 180, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }
    private String upload(MockHttpSession session) throws Exception {
        String response = mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "海报素材验证.png", "image/png", png()))
            .session(session).with(csrf())).andExpect(status().isOk()).andExpect(jsonPath("$.data.width").value(120))
            .andExpect(jsonPath("$.data.height").value(180)).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data").path("id").asText();
    }
    @Test void imagesRequireAdminAndCsrf() throws Exception {
        mvc.perform(get("/api/admin/images")).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "a.png", "image/png", png())).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "a.png", "image/png", png())).session(admin())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/images/11111111111111111111111111111111").with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(storage);
    }
    @Test void rejectsForgedImageAndOversizedDecodeBeforeCloudUpload() throws Exception {
        MockHttpSession session = admin();
        mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "fake.png", "image/png", "<script>alert(1)</script>".getBytes("UTF-8")))
            .session(session).with(csrf())).andExpect(status().isBadRequest());
        // BMP 头部声明超大尺寸，不需要为测试分配超大像素缓冲区。
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "bmp", bytes);
        byte[] data = bytes.toByteArray(); data[18] = 0x29; data[19] = 0x23; data[20] = 0; data[21] = 0; // 9001 像素
        mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "huge.bmp", "image/bmp", data))
            .session(session).with(csrf())).andExpect(status().isBadRequest());
        verify(storage, never()).put(anyString(), any(), anyString());
    }
    @Test void uploadsAreIndexedSearchableAndPubliclyReadable() throws Exception {
        MockHttpSession session = admin(); String id = upload(session);
        assertTrue(id.matches("[a-f0-9]{32}"));
        verify(storage).put(eq("nova/images/" + id + ".png"), any(), eq("image/png"));
        mvc.perform(get("/api/admin/images").session(session).param("q", "海报素材验证"))
            .andExpect(jsonPath("$.data.items[0].url").value("/api/images/" + id));
        when(storage.serveImage(eq("nova/images/" + id + ".png"), eq("image/png"))).thenAnswer(call -> ResponseEntity.ok().contentType(org.springframework.http.MediaType.IMAGE_PNG).body(png()));
        mvc.perform(get("/api/images/" + id)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/api/images/11111111111111111111111111111111")).andExpect(status().isNotFound());
        mvc.perform(get("/api/images/invalid")).andExpect(status().isBadRequest());
    }
    @Test void imageCanBeReusedButCannotBeDeletedWhileReferenced() throws Exception {
        MockHttpSession session = admin(); String id = upload(session), url = "/api/images/" + id;
        String drama = mvc.perform(post("/api/admin/dramas").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"图片复用测试\",\"image\":\"" + url + "\",\"tags\":[]}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        int dramaId = json.readTree(drama).path("data").path("id").asInt();
        mvc.perform(post("/api/admin/storage/series").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"图片文件夹复用测试\",\"image\":\"" + url + "\"}")).andExpect(status().isOk());
        mvc.perform(delete("/api/admin/images/" + id).session(session).with(csrf())).andExpect(status().isConflict());
        jdbc.update("UPDATE nova_drama SET image='' WHERE id=?", dramaId);
        mvc.perform(delete("/api/admin/images/" + id).session(session).with(csrf())).andExpect(status().isConflict());
        jdbc.update("DELETE FROM nova_media_series WHERE image=?", url);
        mvc.perform(delete("/api/admin/images/" + id).session(session).with(csrf())).andExpect(status().isOk());
        verify(storage).delete("nova/images/" + id + ".png");
        mvc.perform(get("/api/images/" + id)).andExpect(status().isNotFound());
    }
    @Test void failedCloudUploadDoesNotLeaveAnIndexedImage() throws Exception {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM nova_image_asset", Integer.class);
        when(storage.put(anyString(), any(), anyString())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, "上传对象失败"));
        mvc.perform(multipart("/api/admin/images").file(new MockMultipartFile("file", "网络失败.png", "image/png", png()))
            .session(admin()).with(csrf())).andExpect(status().isBadGateway());
        assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM nova_image_asset", Integer.class));
    }
}
