package com.shortdrama.entity;
import com.baomidou.mybatisplus.annotation.*;
/**
 * 短剧目录实体，对应 MySQL 的 nova_drama 表。
 * 标签以 JSON 文本存储；服务层负责将其转成数组并补充剧集数量。
 */
@TableName("nova_drama")
public class DramaEntity {
    /**
     * 短剧主键，由数据库序列表分配；示例脚本也可指定初始值。
     */
    @TableId(type = IdType.INPUT) private Integer id;
    /**
     * 中文剧名。
     */
    private String title;
    /**
     * 英文剧名，供展示和搜索使用。
     */
    private String en;
    /**
     * 题材分类，例如都市、甜宠、悬疑。
     */
    private String genre;
    /**
     * 剧情简介。
     */
    private String description;
    /**
     * 海报图片地址。
     */
    private String image;
    /**
     * 评分展示值，对应数据库 DECIMAL 字段；当前初始化数据为示例评分。
     */
    private String rating;
    /**
     * 片库展示角标，例如精选、新剧。
     */
    private String status;
    /**
     * 前端使用的主题色值。
     */
    private String color;
    /**
     * 标签数组的 JSON 字符串，对应数据库 JSON 列。
     */
    private String tags;
    /**
     * 本站播放量随观看累加。后台未编辑该字段时，更新资料须跳过此列。
     */
    @TableField(updateStrategy = FieldStrategy.NOT_NULL)
    private Long views;
    /** 管理员设置的点赞展示基数，实际点赞记录另行统计。 */
    private Long likeBase;
    /** 管理员设置的收藏展示基数，实际收藏记录另行统计。 */
    private Long favoriteBase;
    /** 播放展示基数；真实播放仍写在 views，公开接口返回 views+viewBase。 */
    private Long viewBase;
    public Long getLikeBase() { return likeBase; }
    public void setLikeBase(Long value) { likeBase = value; }
    public Long getFavoriteBase() { return favoriteBase; }
    public void setFavoriteBase(Long value) { favoriteBase = value; }
    public Long getViewBase() { return viewBase; }
    public void setViewBase(Long value) { viewBase = value; }
    public Integer getId() { return id; }
    public void setId(Integer value) { this.id = value; }
    public String getTitle() { return title; }
    public void setTitle(String value) { this.title = value; }
    public String getEn() { return en; }
    public void setEn(String value) { this.en = value; }
    public String getGenre() { return genre; }
    public void setGenre(String value) { this.genre = value; }
    public String getDescription() { return description; }
    public void setDescription(String value) { this.description = value; }
    public String getImage() { return image; }
    public void setImage(String value) { this.image = value; }
    public String getRating() { return rating; }
    public void setRating(String value) { this.rating = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { this.status = value; }
    public String getColor() { return color; }
    public void setColor(String value) { this.color = value; }
    public String getTags() { return tags; }
    public void setTags(String value) { this.tags = value; }
    public Long getViews() { return views; }
    public void setViews(Long value) { this.views = value; }
}
