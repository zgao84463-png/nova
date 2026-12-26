package com.shortdrama;
import com.shortdrama.service.impl.R2StorageServiceImpl;
import com.shortdrama.utils.R2Keys;

import com.shortdrama.config.R2Properties;
import com.shortdrama.service.R2StorageService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** 验证对象 URL 编码与路径校验，避免中文文件名、空格或路径遍历问题。 */
class R2StorageServiceTest {
    @Test void bulkDeleteRejectsBroadOrForeignPrefixesBeforeConnecting() {
        R2StorageService service = new R2StorageServiceImpl(new R2Properties());
        for (String prefix : new String[] {"", "nova/", "nova/series/", "nova/series/11111111111111111111111111111111/", "nova/series/11111111111111111111111111111111/hls/1/", "nova/images/"})
            assertThrows(ResponseStatusException.class, () -> service.deletePrefix(prefix));
    }
    @Test void encodePublicUrlAndRejectTraversal() {
        R2Properties properties = new R2Properties(); properties.setPublicDomain("cdn.stvs.tech");
        R2StorageService service = new R2StorageServiceImpl(properties);
        assertEquals("https://cdn.stvs.tech/nova/%E7%AC%AC%201%E9%9B%86%23.mp4", service.publicUrl("nova/第 1集#.mp4"));
        assertThrows(ResponseStatusException.class, () -> R2Keys.validateKey("nova/../secret.mp4"));
        assertThrows(ResponseStatusException.class, () -> R2Keys.validateKey("/absolute.mp4"));
        assertThrows(ResponseStatusException.class, () -> R2Keys.validateKey("nova/bad\n.mp4"));
        assertThrows(ResponseStatusException.class, () -> service.serve("nova/unsafe.html", null, ""));
    }
}
