package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.config.SiteWorkspaceContext;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SiteBillingServiceImpl implements SiteBillingService {
    private final JdbcTemplate jdbc;private final BillingService billing;
    public SiteBillingServiceImpl(JdbcTemplate jdbc,BillingService billing){this.jdbc=jdbc;this.billing=billing;}
    public List<Map<String,Object>> sites() {
        List<Map<String,Object>> result=new ArrayList<>();
        for(String key:BillingSites.keys()) {
            Map<String,Object> site=new LinkedHashMap<>();site.put("key",key);
            site.put("name",BillingSites.PRIMARY.equals(key)?"NOVA":"glowsshort.com".equals(key)?"GLOWS SHORT":key);
            result.add(site);
        }
        return result;
    }
    public List<Map<String,Object>> products(String site) {
        workspace(site);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_billing_product WHERE site_key=? AND deleted=FALSE ORDER BY sort_order,id",site);
        for(Map<String,Object> row:rows){row.put("product_id",row.get("id"));row.put("id",row.get("site_product_key"));}
        return rows;
    }
    private String physical(String site,String key) {
        workspace(site);
        String id=BillingSites.productId(site,key);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT site_key,site_product_key FROM nova_billing_product WHERE id=? FOR UPDATE",id);
        if(!rows.isEmpty()&&(!site.equals(rows.get(0).get("site_key"))||!key.equals(rows.get(0).get("site_product_key"))))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"套餐编号与其他网站冲突，请更换编号");
        return id;
    }
    private void workspace(String site){BillingSites.require(site);if(SiteWorkspaceContext.enabled()&&!site.equals(SiteWorkspaceContext.current()))throw new ResponseStatusException(HttpStatus.CONFLICT,"请先切换管理网站");}
    @Transactional public void save(String site,String key,BillingService.Product value) {
        String id=physical(site,key);billing.saveProduct(id,value);
        jdbc.update("UPDATE nova_billing_product SET site_key=?,site_product_key=? WHERE id=?",site,key,id);
    }
    @Transactional public void delete(String site,String key) { billing.deleteProduct(physical(site,key)); }
}
