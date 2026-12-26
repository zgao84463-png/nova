package com.shortdrama.entity;
import com.baomidou.mybatisplus.annotation.*;
/**
 * 剧集实体，对应 MySQL 的 nova_episode 表。
 * 同一短剧内的集数由唯一键约束；公开选集接口不会直接返回此实体中的视频地址。
 */
@TableName("nova_episode")
public class EpisodeEntity {
    /**
     * 剧集记录主键；由数据库自增生成，新增剧集后自动回填实体主键。
     */
    @TableId(type = IdType.AUTO) private Integer id;
    /**
     * 所属短剧 ID，对应 nova_drama.id。
     */
    private Integer dramaId;
    /**
     * 剧内集数，从 1 开始，与 dramaId 共同定位一集。
     */
    private Integer number;
    /**
     * 剧集标题，例如“第 1 集”。
     */
    private String title;
    /**
     * MP4 片源地址，仅通过登录保护的片源接口返回。
     */
    private String videoUrl;
    /**
     * 是否为示例片源，供前端显示内容说明。
     */
    private Boolean sample;
    public Integer getId() { return id; }
    public void setId(Integer value) { this.id = value; }
    public Integer getDramaId() { return dramaId; }
    public void setDramaId(Integer value) { this.dramaId = value; }
    public Integer getNumber() { return number; }
    public void setNumber(Integer value) { this.number = value; }
    public String getTitle() { return title; }
    public void setTitle(String value) { this.title = value; }
    public String getVideoUrl() { return videoUrl; }
    public void setVideoUrl(String value) { this.videoUrl = value; }
    public Boolean getSample() { return sample; }
    public void setSample(Boolean value) { this.sample = value; }
}
