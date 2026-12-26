package com.shortdrama.config;

import javax.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/** HLS 处理参数：限制并发与编码资源，部署时可通过环境变量调节。 */
@Component
@Validated
@ConfigurationProperties(prefix = "app.transcode")
public class TranscodeProperties {
    @Pattern(regexp = "auto|encode") private String mode = "auto";
    @Pattern(regexp = "ultrafast|superfast|veryfast|faster|fast|medium|slow") private String preset = "veryfast";
    @Min(18) @Max(32) private int crf = 23;
    @Min(1) @Max(8) private int workers = 2;
    @Min(0) @Max(32) private int encoderThreads = 0;
    @Min(2) @Max(10) private int segmentSeconds = 6;
    @Min(1) @Max(16) private int uploadConcurrency = 4;
    private String ffprobePath = "";
    private boolean adaptiveFirst = true;
    public boolean isAdaptiveFirst() { return adaptiveFirst; }
    public void setAdaptiveFirst(boolean enabled) { adaptiveFirst = enabled; }

    /** 0 表示自动分配；每个任务最多 8 个编码线程，为请求和对象存储留出资源。 */
    public int effectiveThreads() {
        return encoderThreads > 0 ? encoderThreads : Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / workers));
    }
    public String getMode() { return mode; }
    public void setMode(String value) { mode = value; }
    public String getPreset() { return preset; }
    public void setPreset(String value) { preset = value; }
    public int getCrf() { return crf; }
    public void setCrf(int value) { crf = value; }
    public int getWorkers() { return workers; }
    public void setWorkers(int value) { workers = value; }
    public int getEncoderThreads() { return encoderThreads; }
    public void setEncoderThreads(int value) { encoderThreads = value; }
    public int getSegmentSeconds() { return segmentSeconds; }
    public void setSegmentSeconds(int value) { segmentSeconds = value; }
    public int getUploadConcurrency() { return uploadConcurrency; }
    public void setUploadConcurrency(int value) { uploadConcurrency = value; }
    public String getFfprobePath() { return ffprobePath; }
    public void setFfprobePath(String value) { ffprobePath = value; }
}
