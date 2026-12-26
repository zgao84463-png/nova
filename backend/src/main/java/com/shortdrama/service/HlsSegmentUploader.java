package com.shortdrama.service;

import com.shortdrama.config.TranscodeProperties;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import javax.annotation.PreDestroy;
import org.springframework.stereotype.Component;

/** 所有任务共享有限上传线程；分片全部成功后才允许发布播放清单。 */
@Component
public class HlsSegmentUploader {
    private final R2StorageService storage;
    private final ExecutorService pool;
    private final int concurrency;
    public HlsSegmentUploader(R2StorageService storage, TranscodeProperties settings) {
        this.storage = storage; concurrency = settings.getUploadConcurrency();
        pool = Executors.newFixedThreadPool(concurrency, task -> {
            Thread thread = new Thread(task, "hls-segment-upload"); thread.setDaemon(true); return thread;
        });
    }

    /** 每任务采用滑动窗口，失败后停止提交，等待已提交 PUT 完成再返回，保护本地文件生命周期。 */
    public void upload(String prefix, List<Path> segments, IntConsumer progress) throws Exception {
        if (segments.isEmpty()) throw new IllegalStateException("HLS 没有生成视频分片");
        CompletionService<Void> completion = new ExecutorCompletionService<>(pool);
        int next = 0, pending = 0, done = 0;
        Exception failure = null; boolean interrupted = false;
        while ((failure == null && next < segments.size()) || pending > 0) {
            while (failure == null && pending < concurrency && next < segments.size()) {
                Path segment = segments.get(next++);
                try {
                    Runnable upload=com.shortdrama.config.SiteWorkspaceContext.capture(()->storage.put(prefix + segment.getFileName(), segment, "video/mp2t"));
                    completion.submit(() -> { upload.run(); return null; }); pending++;
                } catch (RejectedExecutionException e) { failure = e; }
            }
            if (pending == 0) break;
            try {
                Future<Void> finished = completion.take(); pending--;
                finished.get(); done++;
                if (failure == null) progress.accept(65 + done * 30 / segments.size());
            } catch (InterruptedException e) { interrupted = true; if (failure == null) failure = e; }
              catch (ExecutionException e) { if (failure == null) failure = e.getCause() instanceof Exception ? (Exception)e.getCause() : e; }
              catch (RuntimeException e) { if (failure == null) failure = e; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failure != null) throw failure;
    }
    /** 关闭服务后不接受新的上传，已提交上传继续结束。 */
    @PreDestroy public void close() { pool.shutdown(); }
}
