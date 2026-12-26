package com.shortdrama.service;
import java.util.*;
/**
 * 片库业务契约，将控制器与 MyBatis 数据访问实现解耦。
 * 负责目录查询、详情、选集、剧集校验以及片源信息读取。
 */
public interface CatalogService {
    /**
     * 查询符合条件的短剧。
     * @param query 匹配中文名、英文名或标签的关键词
     * @param genre 题材；空字符串或“全部”表示不限
     * @param sort popular 按热度降序，rating 按评分降序，其余按 ID 升序
     * @return 前端可直接使用的短剧展示数据
     */
    List<Map<String, Object>> list(String query, String genre, String sort);
    /** 数据库分页查询，页码越界时返回最后一页；单页最多 48 条。 */
    default Map<String, Object> page(String genre, String sort, int page, int size) {
        return page("", genre, sort, page, size);
    }
    Map<String, Object> page(String query, String genre, String sort, int page, int size);
    /** 只接收服务端已验证的账户标识，按剧目编号升序返回收藏页。 */
    Map<String, Object> favoritePage(String subject, String query, String genre, int page, int size);
    /** 首页先按排序选 ID，再将各区域的展示数据合并读取。 */
    List<Integer> leadingIds(String genre, String sort, int limit);
    /** 返回片库实际使用的类型，供公开筛选使用。 */
    List<String> genres();
    /** 按配置顺序读取推荐作品，已删除作品自动跳过。 */
    List<Map<String, Object>> selected(List<Integer> ids);
    /**
     * 查询单部短剧的展示数据；不存在时抛出 HTTP 404 对应异常。
     */
    Map<String, Object> get(int id);
    /** 只验证剧目存在且本站已上架，不计算展示数据。 */
    void requireDrama(int id);
    /** 详情的集数直接来自同一次选集查询。 */
    Map<String, Object> detail(int id);
    /**
     * 返回按集数升序排列的选集元数据，不包含视频地址。
     */
    List<Map<String, Object>> episodes(int id);
    /**
     * 校验短剧下的指定集数是否存在；不存在时抛出 HTTP 404 对应异常。
     */
    void validateEpisode(int id, int episode);
    /**
     * 读取片源地址、媒体类型和示例标记；调用方应先通过登录鉴权。
     */
    Map<String, Object> stream(int id, int episode);
}
