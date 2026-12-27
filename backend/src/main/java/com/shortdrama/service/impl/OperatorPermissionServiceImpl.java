package com.shortdrama.service.impl;
import com.shortdrama.service.OperatorPermissionService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/** 权限白名单只覆盖投手工作台；不授予管理员身份和专属财务指标。 */
@Service
public class OperatorPermissionServiceImpl implements OperatorPermissionService {
    private final JdbcTemplate jdbc; private final ObjectMapper json;
    public OperatorPermissionServiceImpl(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    private static final String[][] DEFINITIONS={
        {"my-traffic","我的投流数据","view","查看概览与趋势","groups","维度对比","details","行为与订单明细","export","导出"},
        {"marketing","消耗与 ROI","view","查看首日 ROI 与汇总","entry","录入和修改消耗","returns","365 天回款与批次跟踪","export","导出"},
        {"watch","观看数据分析","view","查看全站观看报表","details","观看会话明细","export","导出"},
        {"traffic","投流与归因","view","查看本人链接、产品与像素","links.manage","管理本人链接","products.manage","管理本人产品","pixels.manage","管理本人像素"},
        {"library","片库管理","view","查看片库资料","preview","分集预览"},
        {"manager-analysis","管理者数据分析","view","显示已授权功能的折叠分析工作台"}
    };
    private Set<String> known(){Set<String> result=new LinkedHashSet<>();for(String[] menu:DEFINITIONS)for(int i=2;i<menu.length;i+=2)result.add(menu[0]+"."+menu[i]);return result;}
    @Override public Set<String> granted(long id){
        List<String> rows=jdbc.queryForList("SELECT permissions FROM nova_operator_permission WHERE operator_id=?",String.class,id);
        if(rows.isEmpty()){Set<String> legacy=known();legacy.remove("manager-analysis.view");return legacy;} // 新入口需显式授权；旧账号原功能保持。
        try{Set<String> result=new LinkedHashSet<>(json.readValue(rows.get(0),new TypeReference<List<String>>(){}));result.retainAll(known());return result;}
        catch(Exception e){return Collections.emptySet();}
    }
    @Override public void require(long id,String key){Set<String> all=granted(id);String menu=key.substring(0,key.indexOf('.'));if(!all.contains(menu+".view")||!all.contains(key))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"您无权使用此功能，请联系管理员分配权限");}
    @Override public Map<String,Object> configuration(long id){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_operator WHERE id=?",Integer.class,id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"投手不存在");
        Map<String,Object> out=new LinkedHashMap<>();out.put("menus",menus());out.put("granted",granted(id));return out;
    }
    @Override public List<Map<String,Object>> menus(){
        List<Map<String,Object>> menus=new ArrayList<>();
        for(String[] d:DEFINITIONS){Map<String,Object> menu=new LinkedHashMap<>();menu.put("id",d[0]);menu.put("name",d[1]);List<Map<String,String>> items=new ArrayList<>();for(int i=2;i<d.length;i+=2){Map<String,String> item=new LinkedHashMap<>();item.put("key",d[0]+"."+d[i]);item.put("name",d[i+1]);items.add(item);}menu.put("functions",items);menus.add(menu);}
        return menus;
    }
    @Override @Transactional public void save(long id,Collection<String> values){
        configuration(id);if(values==null||!known().containsAll(values))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"权限项无效");
        Set<String> result=new LinkedHashSet<>(values);
        for(String key:result){String parent=key.substring(0,key.indexOf('.'))+".view";if(!result.contains(parent))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"子功能需要先开启所属菜单的查看权限");}
        try{jdbc.update("INSERT INTO nova_operator_permission(operator_id,permissions,updated_at) VALUES(?,?,UTC_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE permissions=VALUES(permissions),updated_at=VALUES(updated_at)",id,json.writeValueAsString(result));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
    }
}
