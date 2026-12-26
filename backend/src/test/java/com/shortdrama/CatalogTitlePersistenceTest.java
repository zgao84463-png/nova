package com.shortdrama;
import com.shortdrama.service.impl.CatalogTitleServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class CatalogTitlePersistenceTest {
    @TempDir Path folder;
    @Test void scheduledTranslationCreatesUtf8TextAndSearchDoesNotTranslate()throws Exception{
        JdbcTemplate jdbc=mock(JdbcTemplate.class);ObjectMapper json=new ObjectMapper();CatalogTitleServiceImpl service=new CatalogTitleServiceImpl(jdbc,json);
        ReflectionTestUtils.setField(service,"enabled",true);ReflectionTestUtils.setField(service,"translationFile",folder.resolve("catalog/names.json").toString());
        Map<String,Object> pending=new HashMap<>();pending.put("drama_id",7);pending.put("source_title","月光之恋");Map<String,Object> stored=new LinkedHashMap<>();stored.put("id",7);stored.put("title","Moonlit Love");stored.put("chineseTitle","月光之恋");Map<String,Object> searched=new HashMap<>();searched.put("drama_id",7);searched.put("chinese_title","月光之恋");
        when(jdbc.queryForList(anyString())).thenAnswer(call->{String sql=call.getArgument(0);if(sql.startsWith("SELECT drama_id,source_title"))return Arrays.asList(pending);if(sql.contains("AS chineseTitle"))return Arrays.asList(stored);return Arrays.asList(searched);});
        service.translatePending();Path text=folder.resolve("catalog/names.json");assertEquals("月光之恋",json.readTree(Files.readAllBytes(text)).get(0).get("chineseTitle").asText());
        clearInvocations(jdbc);assertEquals("月光之恋",service.titles().get(7));assertEquals("月光之恋",service.titles().get(7));verify(jdbc,times(2)).queryForList(anyString());verify(jdbc,never()).update(anyString());
        assertEquals(1,Files.list(text.getParent()).count());
    }
}
