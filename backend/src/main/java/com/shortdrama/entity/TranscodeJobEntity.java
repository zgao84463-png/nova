package com.shortdrama.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** 视频上传与转码任务，对应 nova_transcode_job 表。 */
@TableName("nova_transcode_job")
public class TranscodeJobEntity {
    @TableId(type = IdType.AUTO) private Long id;
    private Integer dramaId;
    private Integer episodeNumber;
    private String title;
    private String originalName;
    private String sourcePath;
    private String outputPath;
    private String status;
    private Integer progress;
    private String errorMessage;
    private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    public Long getId() { return id; }
    public void setId(Long v) { id = v; }
    public Integer getDramaId() { return dramaId; }
    public void setDramaId(Integer v) { dramaId = v; }
    public Integer getEpisodeNumber() { return episodeNumber; }
    public void setEpisodeNumber(Integer v) { episodeNumber = v; }
    public String getTitle() { return title; }
    public void setTitle(String v) { title = v; }
    public String getOriginalName() { return originalName; }
    public void setOriginalName(String v) { originalName = v; }
    public String getSourcePath() { return sourcePath; }
    public void setSourcePath(String v) { sourcePath = v; }
    public String getOutputPath() { return outputPath; }
    public void setOutputPath(String v) { outputPath = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer v) { progress = v; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String v) { errorMessage = v; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String v) { createdBy = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { createdAt = v; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime v) { updatedAt = v; }
}
