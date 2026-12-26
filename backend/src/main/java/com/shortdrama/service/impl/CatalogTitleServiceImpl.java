package com.shortdrama.service.impl;
import com.shortdrama.service.CatalogTitleService;
import com.fasterxml.jackson.databind.*;
import java.net.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
/** 仅发送获授权的公开片名；异步翻译失败后重试，不阻塞上传。 */
@Service
public class CatalogTitleServiceImpl implements CatalogTitleService {
    private final JdbcTemplate jdbc;private final ObjectMapper json;
    @Value("${app.catalog.translation-enabled:true}") private boolean enabled;
    @Value("${app.catalog.translation-file:./storage/catalog/chinese-titles.json}") private String translationFile;
    public CatalogTitleServiceImpl(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    @Override public Map<Integer,String> titles(){Map<Integer,String> result=new HashMap<>();for(Map<String,Object> r:jdbc.queryForList("SELECT t.drama_id,t.chinese_title FROM nova_catalog_chinese_title t JOIN nova_drama d ON d.id=t.drama_id AND BINARY d.title=BINARY t.source_title WHERE t.chinese_title<>''"))result.put(((Number)r.get("drama_id")).intValue(),r.get("chinese_title").toString());return result;}
    @Override @Scheduled(initialDelay=30000,fixedDelay=60000) public synchronized void translatePending(){
        if(!enabled)return;
        jdbc.update("INSERT INTO nova_catalog_chinese_title(drama_id,source_title,next_attempt,updated_at) SELECT d.id,d.title,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM nova_drama d LEFT JOIN nova_catalog_chinese_title t ON t.drama_id=d.id WHERE (t.drama_id IS NULL OR BINARY t.source_title<>BINARY d.title) ON DUPLICATE KEY UPDATE source_title=VALUES(source_title),chinese_title='',attempts=0,next_attempt=VALUES(next_attempt),updated_at=VALUES(updated_at)");
        for(Map<String,Object> row:jdbc.queryForList("SELECT drama_id,source_title FROM nova_catalog_chinese_title WHERE drama_id>0 AND chinese_title='' AND next_attempt<=UTC_TIMESTAMP(3) ORDER BY drama_id LIMIT 5")){
            int id=((Number)row.get("drama_id")).intValue();String title=row.get("source_title").toString();
            try{String translated=translate(title);if(translated.isEmpty()||translated.length()>240)throw new IOException("Invalid translation");jdbc.update("UPDATE nova_catalog_chinese_title SET chinese_title=?,attempts=attempts+1,updated_at=UTC_TIMESTAMP(3) WHERE drama_id=? AND BINARY source_title=BINARY ?",translated,id,title);}
            catch(Exception ignored){jdbc.update("UPDATE nova_catalog_chinese_title SET attempts=attempts+1,next_attempt=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 15 MINUTE),updated_at=UTC_TIMESTAMP(3) WHERE drama_id=? AND BINARY source_title=BINARY ?",id,title);}
        }
        persistText();
    }
    /** UTF-8 本地文本供迁移与离线查阅；搜索只读已保存数据，绝不触发翻译。 */
    private void persistText(){
        try{
            Path target=com.shortdrama.config.SiteWorkspaceContext.directory(Paths.get(translationFile).toAbsolutePath().getParent()).resolve(Paths.get(translationFile).getFileName());Files.createDirectories(target.getParent());
            byte[] content=json.writerWithDefaultPrettyPrinter().writeValueAsString(jdbc.queryForList("SELECT t.drama_id AS id,t.source_title AS title,t.chinese_title AS chineseTitle FROM nova_catalog_chinese_title t JOIN nova_drama d ON d.id=t.drama_id AND BINARY d.title=BINARY t.source_title WHERE t.chinese_title<>'' ORDER BY t.drama_id")).getBytes(StandardCharsets.UTF_8);
            if(Files.exists(target)&&Arrays.equals(content,Files.readAllBytes(target)))return;
            Path temp=Files.createTempFile(target.getParent(),"catalog-",".tmp");
            try{Files.write(temp,content);try{Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(temp);}
        }catch(IOException e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("中文片名本地文本写入失败",e);}
    }
    private String translate(String title)throws IOException{
        if(title.matches(".*[\\p{IsHan}].*"))return title;
        URL url=new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q="+URLEncoder.encode(title,"UTF-8"));
        HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setConnectTimeout(2500);c.setReadTimeout(3500);c.setRequestProperty("User-Agent","NovaCatalog/1.0");
        try(InputStream in=c.getInputStream()){JsonNode root=json.readTree(in);StringBuilder result=new StringBuilder();for(JsonNode part:root.path(0))result.append(part.path(0).asText(""));return result.toString().trim();}finally{c.disconnect();}
    }
}
