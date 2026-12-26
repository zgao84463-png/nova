package com.shortdrama;

import com.shortdrama.entity.DramaEntity;
import com.shortdrama.service.AdminCatalogService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** 测试独立创建片库，避免管理员删除示例短剧后接口测试依赖失效；由测试事务回滚。 */
final class TestCatalogFixture {
    static int create(AdminCatalogService catalog,JdbcTemplate jdbc,String title,String genre) {
        DramaEntity drama=new DramaEntity();drama.setTitle(title);drama.setGenre(genre);
        int id=catalog.create(drama,Collections.emptyList()).getId();
        for(int n=1;n<=2;n++)jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,?,?,'https://example.test/sample.mp4',TRUE)",id,n,"Episode "+n);
        return id;
    }
}
