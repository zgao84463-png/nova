package com.shortdrama;

import com.shortdrama.config.TranscodeProperties;
import com.shortdrama.service.HlsSegmentUploader;
import com.shortdrama.service.R2StorageService;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** 验证并行 PUT 的全局上限，以及失败时等待在途上传，防止临时文件过早被删除。 */
class HlsSegmentUploaderTest {
    @Test void parallelUploadsRespectLimitAndReportAllCompletions() throws Exception {
        R2StorageService storage = mock(R2StorageService.class);
        TranscodeProperties settings = new TranscodeProperties(); settings.setUploadConcurrency(2);
        HlsSegmentUploader uploader = new HlsSegmentUploader(storage, settings);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(2), release = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger(), max = new AtomicInteger();
        when(storage.put(anyString(), any(), anyString())).thenAnswer(call -> {
            int current = active.incrementAndGet(); max.accumulateAndGet(current, Math::max); started.countDown();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); return "url"; } finally { active.decrementAndGet(); }
        });
        List<Integer> progress = new ArrayList<>();
        try {
            Future<?> future = caller.submit(() -> { try { uploader.upload("test/", Arrays.asList(Paths.get("1.ts"), Paths.get("2.ts"), Paths.get("3.ts")), progress::add); } catch (Exception e) { throw new RuntimeException(e); } });
            assertTrue(started.await(5, TimeUnit.SECONDS)); assertFalse(future.isDone()); release.countDown(); future.get(5, TimeUnit.SECONDS);
            assertEquals(2, max.get()); assertEquals(Arrays.asList(75, 85, 95), progress);
            verify(storage, times(3)).put(anyString(), any(), eq("video/mp2t"));
        } finally { release.countDown(); uploader.close(); caller.shutdownNow(); }
    }
    @Test void failedUploadStopsSubmissionAndWaitsForInflightPut() throws Exception {
        R2StorageService storage = mock(R2StorageService.class);
        TranscodeProperties settings = new TranscodeProperties(); settings.setUploadConcurrency(2);
        HlsSegmentUploader uploader = new HlsSegmentUploader(storage, settings);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CountDownLatch blocked = new CountDownLatch(1), failure = new CountDownLatch(1), release = new CountDownLatch(1);
        when(storage.put(eq("test/1.ts"), any(), anyString())).thenAnswer(call -> {
            assertTrue(blocked.await(5, TimeUnit.SECONDS)); failure.countDown(); throw new IllegalStateException("模拟 PUT 失败");
        });
        when(storage.put(eq("test/2.ts"), any(), anyString())).thenAnswer(call -> {
            blocked.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)); return "url";
        });
        try {
            Future<?> future = caller.submit(() -> { try { uploader.upload("test/", Arrays.asList(Paths.get("1.ts"), Paths.get("2.ts"), Paths.get("3.ts")), p -> { }); } catch (Exception e) { throw new RuntimeException(e); } });
            assertTrue(failure.await(5, TimeUnit.SECONDS)); assertFalse(future.isDone());
            assertThrows(TimeoutException.class, () -> future.get(200, TimeUnit.MILLISECONDS));
            release.countDown(); assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
            verify(storage, never()).put(eq("test/3.ts"), any(), anyString());
        } finally { release.countDown(); uploader.close(); caller.shutdownNow(); }
    }
}
