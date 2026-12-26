package com.shortdrama.service;

import java.util.*;

/** HomepageService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface HomepageService {
    void init();

    Config config();

    Config save(Config config);

    Map<String, Object> home();

    public static class Config { public Hero hero=new Hero(); public List<Section> sections=new ArrayList<>(); public ExitRecommendations exitRecommendations=new ExitRecommendations(); }

    public static class ExitRecommendations { public boolean enabled=true; public List<Integer> dramaIds=new ArrayList<>(); }

    public static class Hero { public boolean enabled=true; public String image=""; public List<Integer> dramaIds=new ArrayList<>(); }

    public static class Section {
        public String id,title,layout="posters",mode="popular",genre="";
        public boolean enabled=true; public int limit=12; public List<Integer> dramaIds=new ArrayList<>();
    }
}
