package com.shortdrama.service;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

/** 大文件流式分片上传：共享四个工作线程，每个文件最多三个在途分片，不把视频读入内存。 */
public class R2MultipartUploader implements AutoCloseable {
    public static final long THRESHOLD = 32L * 1024 * 1024;
    public static final long PART_SIZE = 16L * 1024 * 1024;
    private final ExecutorService workers;

    public R2MultipartUploader() {
        AtomicInteger number = new AtomicInteger();
        workers = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), task -> {
            Thread thread = new Thread(task, "r2-upload-part-" + number.incrementAndGet()); thread.setDaemon(true); return thread;
        });
    }

    /** 分片可由 SDK 独立重试，最终按编号合并；任意分片失败则取消并中止本次上传。 */
    public void upload(S3Client client, String bucket, String key, Path file, long size, String mime) throws Exception {
        long partSize = Math.max(PART_SIZE, (size + 9999) / 10000);
        int count = (int)((size + partSize - 1) / partSize);
        String uploadId = client.createMultipartUpload(CreateMultipartUploadRequest.builder().bucket(bucket).key(key)
            .contentType(mime).cacheControl("public, max-age=31536000, immutable").build()).uploadId();
        if (uploadId == null || uploadId.isEmpty()) throw new IOException("对象存储未返回分片上传 ID");
        List<Future<CompletedPart>> inFlight = new ArrayList<>();
        CompletionService<CompletedPart> completions = new ExecutorCompletionService<>(workers);
        List<CompletedPart> completed = new ArrayList<>();
        boolean saved = false;
        try {
            int next = 1;
            for (; next <= Math.min(3, count); next++) inFlight.add(submit(completions, client, bucket, key, uploadId, file, size, partSize, next));
            while (completed.size() < count) {
                Future<CompletedPart> ready = completions.take(); inFlight.remove(ready);
                completed.add(ready.get());
                if (next <= count) inFlight.add(submit(completions, client, bucket, key, uploadId, file, size, partSize, next++));
            }
            completed.sort(Comparator.comparingInt(CompletedPart::partNumber));
            client.completeMultipartUpload(CompleteMultipartUploadRequest.builder().bucket(bucket).key(key).uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(completed).build()).build());
            saved = true;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception) throw (Exception)e.getCause();
            throw e;
        } finally {
            for (Future<CompletedPart> pending : inFlight) pending.cancel(true);
            if (!saved) {
                // 清理失败不覆盖原错误；R2 生命周期规则可兜底清理网络中断留下的未完成分片。
                try { client.abortMultipartUpload(AbortMultipartUploadRequest.builder().bucket(bucket).key(key).uploadId(uploadId).build()); }
                catch (Exception ignored) { }
            }
        }
    }

    /** 每次重试重新打开指定文件区间，不依赖大缓冲区恢复输入流。 */
    private Future<CompletedPart> submit(CompletionService<CompletedPart> completions, S3Client client, String bucket,
            String key, String uploadId, Path file, long size, long partSize, int number) {
        long offset = (number - 1L) * partSize, length = Math.min(partSize, size - offset);
        return completions.submit(() -> {
            try (FileSliceProvider source = new FileSliceProvider(file, offset, length)) {
                UploadPartResponse response = client.uploadPart(UploadPartRequest.builder().bucket(bucket).key(key)
                    .uploadId(uploadId).partNumber(number).contentLength(length).build(),
                    RequestBody.fromContentProvider(source, length, "application/octet-stream"));
                if (response.eTag() == null || response.eTag().isEmpty()) throw new IOException("分片未返回校验标识");
                return CompletedPart.builder().partNumber(number).eTag(response.eTag()).build();
            }
        });
    }

    /** 只读取一个分片的文件范围；重开流先关闭上一轮连接，防止文件描述符泄漏。 */
    private static class FileSliceProvider implements ContentStreamProvider, AutoCloseable {
        private final Path path;
        private final long offset, length;
        private InputStream current;
        FileSliceProvider(Path path, long offset, long length) { this.path = path; this.offset = offset; this.length = length; }
        @Override public InputStream newStream() {
            try {
                close();
                FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
                try { channel.position(offset); }
                catch (IOException e) { channel.close(); throw e; }
                current = new FilterInputStream(Channels.newInputStream(channel)) {
                    private long remaining = length;
                    @Override public int read() throws IOException {
                        if (remaining == 0) return -1;
                        int value = super.read(); if (value < 0) throw new EOFException("视频分片提前结束"); remaining--; return value;
                    }
                    @Override public int read(byte[] bytes, int start, int count) throws IOException {
                        if (count == 0) return 0;
                        if (remaining == 0) return -1;
                        int actual = in.read(bytes, start, (int)Math.min(count, remaining));
                        if (actual < 0) throw new EOFException("视频分片提前结束"); remaining -= actual; return actual;
                    }
                    @Override public long skip(long count) throws IOException {
                        long skipped = in.skip(Math.min(Math.max(0, count), remaining)); remaining -= skipped; return skipped;
                    }
                };
                return current;
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        @Override public void close() throws IOException { if (current != null) { try { current.close(); } finally { current = null; } } }
    }

    /** 随后端关闭共享分片线程池。 */
    @Override public void close() { workers.shutdownNow(); }
}
