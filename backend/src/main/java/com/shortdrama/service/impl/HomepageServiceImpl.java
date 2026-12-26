package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.config.SiteWorkspaceContext;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 首页推荐配置持久化：管理员设置轮播与版块，公开接口仅返回展示资料。 */
@Service("homepageService")
@DependsOn("databaseSchemaInitializer")
public class HomepageServiceImpl implements HomepageService {
    private static final long HOME_CACHE_MILLIS = 15_000L;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CatalogService catalog;
    @org.springframework.beans.factory.annotation.Autowired private PosterService posters;
    private final Map<String, CachedHome> homeCache = new ConcurrentHashMap<>();
    public HomepageServiceImpl(JdbcTemplate jdbc, ObjectMapper json, CatalogService catalog) {
        this.jdbc=jdbc; this.json=json; this.catalog=catalog;
    }
    /** 增量建表并写入默认配置，已有配置不会被覆盖。 */
    @Override
    @PostConstruct public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_homepage (id INT PRIMARY KEY, config_json LONGTEXT NOT NULL, updated_at DATETIME(3) NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        Config config=new Config(); config.sections.add(section("trending", "Trending now", "posters", "popular", 12));
        config.sections.add(section("moments", "Stories you'll love", "details", "latest", 6));
        jdbc.update("INSERT IGNORE INTO nova_homepage(id,config_json,updated_at) VALUES (1,?,NOW(3))", encode(config));
    }
    private Section section(String id,String title,String layout,String mode,int limit) {
        Section s=new Section();s.id=id;s.title=title;s.layout=layout;s.mode=mode;s.limit=limit;return s;
    }
    @Override
    public Config config() {
        try { return json.readValue(jdbc.queryForObject("SELECT config_json FROM nova_homepage WHERE id=1",String.class),Config.class); }
        catch (java.io.IOException e) { throw new IllegalStateException("首页配置读取失败",e); }
    }
    /** 对所有配置先校验，再原子保存；不会将临时预览内容写入配置。 */
    @Override
    @Transactional public Config save(Config config) {
        if(config==null || config.hero==null || config.sections==null || config.sections.size()>6) bad("最多配置 6 个推荐版块");
        validateIds(config.hero.dramaIds,6);config.hero.image=clean(config.hero.image,2048);
        if(config.exitRecommendations==null) bad("退出推荐配置不能为空");
        validateIds(config.exitRecommendations.dramaIds,6);
        if(!config.hero.image.isEmpty() && !(config.hero.image.startsWith("https://") || config.hero.image.startsWith("http://") || config.hero.image.startsWith("/api/images/"))) bad("推荐图片地址无效");
        Set<String> keys=new HashSet<>();
        for(Section s:config.sections) {
            if(s==null || s.id==null || !s.id.matches("[a-zA-Z0-9_-]{1,40}") || !keys.add(s.id)) bad("版块编号无效或重复");
            s.title=clean(s.title,80);if(s.title.isEmpty()) bad("推荐标题不能为空");
            if(!Arrays.asList("posters","details").contains(s.layout)) bad("推荐布局无效");
            if(!Arrays.asList("manual","popular","rating","latest").contains(s.mode)) bad("推荐排序无效");
            if(s.limit<1 || s.limit>24) bad("推荐展示数量需在 1 到 24 之间");
            s.genre=clean(s.genre,100);validateIds(s.dramaIds,24);
        }
        jdbc.update("UPDATE nova_homepage SET config_json=?,updated_at=NOW(3) WHERE id=1",encode(config));
        String site=SiteWorkspaceContext.current();
        if(TransactionSynchronizationManager.isSynchronizationActive()){
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCommit(){homeCache.remove(site);}
            });
        } else homeCache.remove(site);
        return config;
    }
    /** 检查引用存在性；公开读取时，后来被删除的推荐作品自动跳过。 */
    private void validateIds(List<Integer> ids,int max) {
        if(ids==null || ids.size()>max || new HashSet<>(ids).size()!=ids.size()) bad("推荐作品重复或数量超出限制");
        if(ids.isEmpty()) return;
        for(Integer id:ids) if(id==null || id<1) bad("推荐短剧不存在，请重新选择");
        String marks=String.join(",",Collections.nCopies(ids.size(),"?"));
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama WHERE id IN ("+marks+")",Integer.class,ids.toArray())!=ids.size())
            bad("推荐短剧不存在，请重新选择");
    }
    private String clean(String text,int limit) {
        if(text==null) return "";text=text.trim();if(text.length()>limit) bad("配置文本过长");return text;
    }
    private void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private String encode(Config config) {
        try { return json.writeValueAsString(config); } catch(java.io.IOException e) { throw new IllegalStateException(e); }
    }
    /** 首页自动排序使用有上限的分页查询，手动推荐严格保留管理员排序。 */
    @Override
    public Map<String,Object> home() {
        if(TransactionSynchronizationManager.isActualTransactionActive())return buildHome();
        CachedHome cached=homeCache.computeIfAbsent(SiteWorkspaceContext.current(),key->new CachedHome());
        synchronized(cached) {
            if(cached.value==null || System.nanoTime()-cached.createdAt>=HOME_CACHE_MILLIS*1_000_000L){
                cached.value=buildHome();
                cached.createdAt=System.nanoTime();
            }
            return cached.value;
        }
    }
    /** 同一题材和排序只取一次候选 ID。全页共用一批剧目、集数及互动数据。 */
    private Map<String,Object> buildHome() {
        Config c=config();
        ExitRecommendations exit=c.exitRecommendations==null ? new ExitRecommendations() : c.exitRecommendations;
        List<Integer> heroIds=c.hero.enabled ? c.hero.dramaIds : Collections.emptyList();
        List<Integer> exitIds=!exit.enabled ? Collections.emptyList() :
            exit.dramaIds.isEmpty() ? c.hero.dramaIds : exit.dramaIds;

        Map<List<String>,Integer> limits=new LinkedHashMap<>();
        List<String> popular=Arrays.asList("","popular");
        if((c.hero.enabled && heroIds.isEmpty()) || (exit.enabled && exitIds.isEmpty())) limits.put(popular,6);
        Set<Integer> ids=new LinkedHashSet<>(heroIds);
        ids.addAll(exitIds);
        for(Section s:c.sections) {
            if(!s.enabled) continue;
            if("manual".equals(s.mode)) ids.addAll(s.dramaIds);
            else limits.merge(Arrays.asList(s.genre,s.mode),s.limit,Math::max);
        }
        Map<List<String>,List<Integer>> rankings=new HashMap<>();
        limits.forEach((key,limit)->{
            List<Integer> ranked=catalog.leadingIds(key.get(0),key.get(1),limit);
            rankings.put(key,ranked);
            ids.addAll(ranked);
        });
        if(c.hero.enabled && heroIds.isEmpty()) heroIds=rankings.get(popular);
        if(exit.enabled && exitIds.isEmpty()) exitIds=rankings.get(popular);

        Map<Integer,Map<String,Object>> cards=new HashMap<>();
        if(!ids.isEmpty()) {
            for(Map<String,Object> item:catalog.selected(new ArrayList<>(ids))) {
                Map<String,Object> card=item;
                if (posters!=null && item.get("image")!=null && !item.containsKey("posterSizes")) {
                    Map<String,String> sizes=posters.variants(item.get("image").toString(),true);
                    if (!sizes.isEmpty()) {
                        card=new LinkedHashMap<>(item);
                        card.put("posterSizes",sizes);
                    }
                }
                cards.put(((Number)item.get("id")).intValue(),card);
            }
        }

        Map<String,Object> result=new LinkedHashMap<>();
        Map<String,Object> hero=new LinkedHashMap<>();
        hero.put("enabled",c.hero.enabled);hero.put("image",c.hero.image);
        hero.put("items",ordered(cards,heroIds,6));
        result.put("hero",hero);
        List<Map<String,Object>> sections=new ArrayList<>();
        for(Section s:c.sections) {
            if(!s.enabled) continue;
            boolean manual="manual".equals(s.mode);
            List<Integer> order=manual ? s.dramaIds : rankings.get(Arrays.asList(s.genre,s.mode));
            Map<String,Object> section=new LinkedHashMap<>();
            section.put("id",s.id);section.put("title",s.title);section.put("layout",s.layout);
            section.put("genre",s.genre);section.put("sort",manual ? "popular" : s.mode);
            section.put("items",ordered(cards,order,s.limit));sections.add(section);
        }
        result.put("sections",sections);
        Map<String,Object> recommendations=new LinkedHashMap<>();
        recommendations.put("enabled",exit.enabled);
        recommendations.put("items",ordered(cards,exitIds,6));
        result.put("exitRecommendations",recommendations);
        return result;
    }

    /** 先过滤已删除及未上架作品，再按展示位限制截取，保留管理员顺序。 */
    private List<Map<String,Object>> ordered(Map<Integer,Map<String,Object>> cards,List<Integer> ids,int limit) {
        List<Map<String,Object>> items=new ArrayList<>();
        for(Integer id:ids) {
            Map<String,Object> card=cards.get(id);
            if(card!=null) items.add(card);
            if(items.size()==limit) break;
        }
        return items;
    }
    private static final class CachedHome {
        long createdAt;
        Map<String,Object> value;
    }
}
