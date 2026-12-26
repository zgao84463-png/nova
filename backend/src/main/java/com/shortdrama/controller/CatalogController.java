package com.shortdrama.controller;
import com.shortdrama.service.CatalogService;
import com.shortdrama.utils.R;
import java.util.*;
import org.springframework.web.bind.annotation.*;
/**
 * 短剧目录接口，负责接收查询条件并返回统一响应。
 * 片库和剧集信息允许游客读取，片源接口按游客或登录账户的支付权益判断访问权限。
 */
@RestController
@RequestMapping("/api")
@org.springframework.transaction.annotation.Transactional
public class CatalogController {
    private final CatalogService catalog;
    private final com.shortdrama.service.AccountIdentityService identity;
    private final com.shortdrama.service.BillingService billing;
    /**
     * 注入片库业务服务，控制器不直接访问数据库。
     */
    public CatalogController(CatalogService catalog, com.shortdrama.service.AccountIdentityService identity, com.shortdrama.service.BillingService billing) { this.catalog = catalog; this.identity = identity; this.billing = billing; }
    /**
     * 查询片库，可按关键词、题材以及热度或评分筛选排序。
     * @param q 搜索词；空字符串表示不按关键词筛选
     * @param genre 题材；空字符串或“全部”表示不限题材
     * @param sort popular 为热度降序，rating 为评分降序，其余按 ID 升序
     * @return 包含短剧列表的统一响应
     */
    @GetMapping("/dramas")
    public R list(@RequestParam(defaultValue="") String q, @RequestParam(defaultValue="") String genre,
            @RequestParam(defaultValue="featured") String sort) { return R.data(catalog.list(q, genre, sort)); }
    /** 公开分类筛选与数据库分页，不读取视频地址。 */
    @GetMapping("/dramas/page")
    public R page(@RequestParam(defaultValue="") String q, @RequestParam(defaultValue="") String genre, @RequestParam(defaultValue="popular") String sort,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="24") int size) {
        return R.data(catalog.page(q, genre, sort, page, size));
    }
    @GetMapping("/dramas/genres") public R genres() { return R.data(catalog.genres()); }
    /**
     * 返回指定短剧的详情及选集列表；不在公开详情中返回视频地址。
     * @param id 短剧主键
     * @return 短剧详情；不存在时由服务层抛出 HTTP 404
     */
    @GetMapping("/dramas/{id}")
    public R detail(@PathVariable int id) {
        Map<String, Object> result = catalog.detail(id);
        identity.activity(identity.subject(),"VIEW_DRAMA",Integer.toString(id));
        result.put("pricing", billing.pricing(id)); return R.data(result);
    }
    /**
     * 返回游客或登录用户获准观看的片源地址（HLS 或 MP4）及示例标记。
     * @param id 短剧主键
     * @param episode 从 1 开始的集数
     * @return 播放所需的片源信息
     */
    @GetMapping("/dramas/{id}/episodes/{episode}/stream")
    public R stream(@PathVariable int id, @PathVariable int episode) { String subject=identity.subject(); billing.requireWatch(subject,id,episode); return R.data(catalog.stream(id, episode)); }
    /**
     * 提供轻量存活检查；此方法不检查数据库或 Google 服务的可用性。
     */
    @GetMapping("/health") public R health() { return R.data(Collections.singletonMap("status", "ok")); }
}
