package com.shortdrama;
import com.shortdrama.service.impl.R2StorageServiceImpl;

import com.shortdrama.config.R2Properties;
import com.shortdrama.service.R2StorageService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** 无 R2 密钥验证 CDN 只重定向、不建立存储连接，且仍拒绝无效请求。 */
class R2CdnPlaybackTest {
    private R2StorageService storage() {
        R2Properties config = new R2Properties();
        config.setPlaybackMode("cdn");
        config.setPublicDomain("cdn.stvs.tech");
        return new R2StorageServiceImpl(config);
    }
    @Test void hlsAndRangePreviewRedirectWithoutReadingStorage() {
        R2StorageService storage = storage();
        for (String file : new String[] {"index.m3u8", "segment000.ts", "原片 1.mp4"}) {
            ResponseEntity<?> response = storage.serve("nova/series/test/" + file, "bytes=0-1023", "/api/preview?key=");
            assertEquals(302, response.getStatusCodeValue());
            assertEquals(storage.publicUrl("nova/series/test/" + file), response.getHeaders().getLocation().toString());
            assertEquals("private, no-store", response.getHeaders().getCacheControl());
            assertNull(response.getBody());
        }
    }
    @Test void cdnStillRejectsUnsafeKeysNonMediaAndMalformedRange() {
        R2StorageService storage = storage();
        assertThrows(ResponseStatusException.class, () -> storage.serve("nova/../secret.mp4", null, ""));
        assertThrows(ResponseStatusException.class, () -> storage.serve("nova/page.html", null, ""));
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
            () -> storage.serve("nova/video.mp4", "bytes=0-1,4-5", ""));
        assertEquals(416, error.getStatus().value());
    }
}
