package com.shortdrama;
import com.shortdrama.service.impl.R2StorageServiceImpl;

import com.shortdrama.config.R2Properties;
import com.shortdrama.service.R2MultipartUploader;
import com.shortdrama.service.R2StorageService;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 校验分片并行、边界与重试流、按序合并、失败中止以及小文件快速路径。 */
class R2MultipartUploaderTest {
    @Test void parallelPartsUseExactReplayableRangesAndCompleteInNumberOrder() throws Exception {
        S3Client client = mock(S3Client.class);
        when(client.createMultipartUpload(any(CreateMultipartUploadRequest.class))).thenReturn(CreateMultipartUploadResponse.builder().uploadId("test-upload").build());
        Path file = Files.createTempFile("r2-parts-test-", ".mp4");
        long size = 33L * 1024 * 1024 + 17;
        try (RandomAccessFile data = new RandomAccessFile(file.toFile(), "rw")) {
            data.setLength(size);
            for (int n = 1; n <= 3; n++) {
                long offset = (n - 1) * R2MultipartUploader.PART_SIZE;
                data.seek(offset); data.write(0x20 + n);
                data.seek(Math.min(offset + R2MultipartUploader.PART_SIZE, size) - 1); data.write(0x70 + n);
            }
        }
        CountDownLatch allStarted = new CountDownLatch(3), laterPartsDone = new CountDownLatch(2);
        AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
        when(client.uploadPart(any(UploadPartRequest.class), any(RequestBody.class))).thenAnswer(call -> {
            UploadPartRequest request = call.getArgument(0); RequestBody body = call.getArgument(1);
            int n = request.partNumber(), current = active.incrementAndGet(); peak.accumulateAndGet(current, Math::max);
            allStarted.countDown(); assertTrue(allStarted.await(5, TimeUnit.SECONDS), "分片需要同时进行");
            try {
                InputStream first = body.contentStreamProvider().newStream(); assertEquals(0x20 + n, first.read());
                try (InputStream retry = body.contentStreamProvider().newStream()) {
                    assertThrows(IOException.class, first::read);
                    assertEquals(0x20 + n, retry.read());
                    long bytes = 1; byte[] buffer = new byte[8192]; int count, last = 0;
                    while ((count = retry.read(buffer)) != -1) { bytes += count; last = buffer[count - 1] & 255; }
                    assertEquals(request.contentLength().longValue(), bytes); assertEquals(0x70 + n, last);
                }
                if (n != 1) laterPartsDone.countDown();
                else assertTrue(laterPartsDone.await(5, TimeUnit.SECONDS));
                return UploadPartResponse.builder().eTag("part-" + n).build();
            } finally { active.decrementAndGet(); }
        });
        try (R2MultipartUploader uploader = new R2MultipartUploader()) {
            uploader.upload(client, "test", "nova/a.mp4", file, size, "video/mp4");
            assertEquals(3, peak.get());
            org.mockito.ArgumentCaptor<CompleteMultipartUploadRequest> completed = org.mockito.ArgumentCaptor.forClass(CompleteMultipartUploadRequest.class);
            verify(client).completeMultipartUpload(completed.capture());
            List<CompletedPart> parts = completed.getValue().multipartUpload().parts();
            assertEquals(3, parts.size());
            for (int i = 0; i < parts.size(); i++) { assertEquals(i + 1, parts.get(i).partNumber()); assertEquals("part-" + (i + 1), parts.get(i).eTag()); }
            verify(client, never()).abortMultipartUpload(any(AbortMultipartUploadRequest.class));
        } finally { Files.deleteIfExists(file); }
    }

    @Test void failedPartAbortsInsteadOfPublishingAnIncompleteObject() throws Exception {
        S3Client client = mock(S3Client.class);
        when(client.createMultipartUpload(any(CreateMultipartUploadRequest.class))).thenReturn(CreateMultipartUploadResponse.builder().uploadId("failed-upload").build());
        when(client.uploadPart(any(UploadPartRequest.class), any(RequestBody.class))).thenAnswer(call -> {
            if (((UploadPartRequest)call.getArgument(0)).partNumber() == 2) throw S3Exception.builder().statusCode(403).message("denied").build();
            return UploadPartResponse.builder().eTag("ok").build();
        });
        Path file = Files.createTempFile("r2-abort-test-", ".mp4");
        try (R2MultipartUploader uploader = new R2MultipartUploader()) {
            assertThrows(S3Exception.class, () -> uploader.upload(client, "test", "nova/a.mp4", file, 33L * 1024 * 1024, "video/mp4"));
            verify(client).abortMultipartUpload(argThat((AbortMultipartUploadRequest r) -> "failed-upload".equals(r.uploadId())));
            verify(client, never()).completeMultipartUpload(any(CompleteMultipartUploadRequest.class));
        } finally { Files.deleteIfExists(file); }
    }

    @Test void smallFilesStillUseOnePutRequest() throws Exception {
        R2Properties config = new R2Properties(); config.setEnabled(true); config.setBucket("test"); config.setAccessKeyId("test");
        config.setSecretAccessKey("test"); config.setEndpoint("https://example.com"); config.setPublicDomain("cdn.example.com");
        R2StorageService service = new R2StorageServiceImpl(config); S3Client client = mock(S3Client.class);
        ReflectionTestUtils.setField(service, "client", client);
        Path file = Files.createTempFile("r2-small-test-", ".png"); Files.write(file, new byte[] { 1, 2, 3 });
        try {
            assertEquals("https://cdn.example.com/nova/a.png", service.put("nova/a.png", file, "image/png"));
            verify(client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
            verify(client, never()).createMultipartUpload(any(CreateMultipartUploadRequest.class));
        } finally { service.close(); Files.deleteIfExists(file); }
    }
}
