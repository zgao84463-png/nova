package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.StaffAccessService;
import com.shortdrama.utils.AdminTime;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.servlet.http.HttpSession;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.jdbc.JdbcDaoImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Studio identities live in the primary database. Business queries stay in the selected workspace. */
@Service
public class StaffAccessServiceImpl implements StaffAccessService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
    private final String administrator;

    public StaffAccessServiceImpl(@Qualifier("productionDataSource") DataSource primary,
                                  @Value("${app.admin-username:}") String administrator) {
        this.administrator = administrator.trim();
        db = new JdbcTemplate(primary);
        tx = new TransactionTemplate(new DataSourceTransactionManager(primary));
        JdbcDaoImpl users = new JdbcDaoImpl();
        users.setDataSource(primary);
        users.setUsersByUsernameQuery("SELECT username,password_hash,enabled FROM studio_staff WHERE username=?");
        users.setAuthoritiesByUsernameQuery("SELECT DISTINCT s.username,CONCAT(a.site,':',p.permission) " +
            "FROM studio_staff s JOIN studio_staff_role a ON a.staff_id=s.id " +
            "JOIN studio_role r ON r.id=a.role_id AND r.enabled=TRUE " +
            "JOIN studio_role_permission p ON p.role_id=r.id WHERE s.username=?");
        provider.setUserDetailsService(users);
        provider.setPasswordEncoder(encoder);
    }

    @Override public boolean reserved(String username) {
        return !DemoDataSourceContext.isDemo() &&
            db.queryForObject("SELECT COUNT(*) FROM studio_staff WHERE username=?", Integer.class, username) > 0;
    }

    @Override public boolean login(String username, String password, HttpSession session) {
        if (DemoDataSourceContext.isDemo() || username == null || password == null || username.length()>64 ||
                password.getBytes(StandardCharsets.UTF_8).length>72 || username.equalsIgnoreCase(administrator)) return false;
        return Boolean.TRUE.equals(tx.execute(status -> {
            List<Map<String,Object>> matches = db.queryForList(
                "SELECT id,revision,username,enabled,IF(locked_until>UTC_TIMESTAMP(3),1,0) AS locked " +
                "FROM studio_staff WHERE username=? FOR UPDATE", username);
            if (matches.isEmpty()) return false;
            Map<String,Object> row = matches.get(0);
            if (!Boolean.TRUE.equals(row.get("enabled")) || number(row,"locked")>0) return false;
            long id = number(row,"id");
            try {
                provider.authenticate(new UsernamePasswordAuthenticationToken(username, password));
            } catch (AuthenticationException rejected) {
                db.update("UPDATE studio_staff SET failed_attempts=IF(locked_until IS NULL,failed_attempts+1,1)," +
                    "locked_until=IF(failed_attempts>=5,UTC_TIMESTAMP(3)+INTERVAL 15 MINUTE,NULL) WHERE id=?",id);
                return false;
            }
            db.update("UPDATE studio_staff SET failed_attempts=0,locked_until=NULL,last_login=UTC_TIMESTAMP(3) WHERE id=?",id);
            session.setAttribute(ID, id);
            session.setAttribute(REVISION, number(row,"revision"));
            session.setMaxInactiveInterval(5*60*60);
            return true;
        }));
    }

    /** No privilege snapshot in the session. The join rechecks account, role, site and revision together. */
    @Override public Map<String,Object> current(HttpSession session) {
        if (session==null || DemoDataSourceContext.isDemo() || !(session.getAttribute(ID) instanceof Long)
                || !(session.getAttribute(REVISION) instanceof Long)) return null;
        Map<String,Object> user = new LinkedHashMap<>();
        Map<String,Set<String>> grants = new LinkedHashMap<>();
        Map<String,Set<String>> names = new LinkedHashMap<>();
        List<String> sites = SiteWorkspaceContext.sites();
        db.query("SELECT s.id,s.name,s.username,a.site,r.name AS role_name,p.permission " +
            "FROM studio_staff s LEFT JOIN studio_staff_role a ON a.staff_id=s.id " +
            "LEFT JOIN studio_role r ON r.id=a.role_id AND r.enabled=TRUE " +
            "LEFT JOIN studio_role_permission p ON p.role_id=r.id " +
            "WHERE s.id=? AND s.revision=? AND s.enabled=TRUE ORDER BY a.site,r.id,p.permission",
            (RowCallbackHandler) rs -> {
                if (user.isEmpty()) {
                    user.put("id",rs.getLong("id"));
                    user.put("name",rs.getString("name"));
                    user.put("username",rs.getString("username"));
                }
                String site=rs.getString("site"), key=rs.getString("permission");
                if (key==null || !sites.contains(site)) return;
                grants.computeIfAbsent(site, k -> new LinkedHashSet<>()).add(key);
                names.computeIfAbsent(site, k -> new LinkedHashSet<>()).add(rs.getString("role_name"));
            }, session.getAttribute(ID), session.getAttribute(REVISION));
        if (user.isEmpty()) return null;
        for (String key : StaffPermissions.shared()) {
            if (!sites.stream().allMatch(site -> grants.getOrDefault(site,Collections.emptySet()).contains(key)))
                grants.values().forEach(keys -> keys.remove(key));
        }
        for (Set<String> keys : grants.values()) keys.removeIf(key -> !StaffPermissions.valid(key,keys));
        grants.values().removeIf(Set::isEmpty);
        names.keySet().retainAll(grants.keySet());
        user.put("permissions",grants);
        user.put("roles",names);
        return user;
    }

    @Override @SuppressWarnings("unchecked")
    public void requireAny(HttpSession session, String... permissions) {
        Map<String,Object> user = current(session);
        if (user==null) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"后台会话已失效，请重新登录");
        Map<String,Set<String>> grants = (Map<String,Set<String>>) user.get("permissions");
        String site = SiteWorkspaceContext.current();
        Set<String> keys = grants.getOrDefault(site,Collections.emptySet());
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
            user.get("id"),null,AuthorityUtils.createAuthorityList(keys.toArray(new String[0])));
        if (!AuthorityAuthorizationManager.hasAnyAuthority(permissions).check(() -> auth,site).isGranted())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有本站此项权限，请联系管理员");
    }

    private static long number(Map<String,Object> row, String key) {
        return ((Number)row.get(key)).longValue();
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    private static void changed(int rows) {
        if (rows!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"内容已变更，请刷新权限管理后重试");
    }

    private static String name(String raw, int limit) {
        String text = Objects.toString(raw,"").trim();
        check(!text.isEmpty() && text.length()<=limit && text.chars().noneMatch(Character::isISOControl),
            "请填写有效名称，最多 "+limit+" 个字符");
        return text;
    }

    private void audit(String actor, String action, String target, String detail) {
        db.update("INSERT INTO studio_access_audit(actor,action,target,detail,created_at) VALUES(?,?,?,?,UTC_TIMESTAMP(3))",
            actor,action,target,detail);
    }

    @Override public Map<String,Object> directory() {
        return tx.execute(status -> {
            Map<String,Object> out = new LinkedHashMap<>();
            out.put("menus",StaffPermissions.menus());
            out.put("shared",StaffPermissions.shared());
            out.put("sites",SiteWorkspaceContext.sites());
            List<Map<String,Object>> roles = db.queryForList("SELECT id,name,description,enabled,revision FROM studio_role ORDER BY id");
            Map<Long,List<String>> permissions = new HashMap<>();
            db.query("SELECT role_id,permission FROM studio_role_permission ORDER BY role_id,permission",
                (RowCallbackHandler) rs -> permissions.computeIfAbsent(rs.getLong(1),k -> new ArrayList<>()).add(rs.getString(2)));
            for (Map<String,Object> role : roles)
                role.put("permissions",permissions.getOrDefault(number(role,"id"),Collections.emptyList()));
            out.put("roles",roles);
            List<Map<String,Object>> staff = db.queryForList("SELECT id,username,name,enabled,revision,last_login," +
                "IF(locked_until>UTC_TIMESTAMP(3),locked_until,NULL) AS locked_until FROM studio_staff ORDER BY id DESC");
            Map<Long,Map<String,List<Long>>> assignments = new HashMap<>();
            db.query("SELECT staff_id,site,role_id FROM studio_staff_role ORDER BY site,role_id", (RowCallbackHandler) rs ->
                assignments.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>())
                    .computeIfAbsent(rs.getString(2), k -> new ArrayList<>()).add(rs.getLong(3)));
            for (Map<String,Object> account : staff)
                account.put("assignments",assignments.getOrDefault(number(account,"id"),Collections.emptyMap()));
            out.put("staff",AdminTime.utcRows(staff,"last_login","locked_until"));
            out.put("audit",AdminTime.utcRows(db.queryForList("SELECT id,actor,action,target,detail,created_at " +
                "FROM studio_access_audit ORDER BY id DESC LIMIT 100"),"created_at"));
            return out;
        });
    }

    @Override public void saveRole(Long id, RoleForm form, String actor) {
        String title = name(form.name,50);
        String description = Objects.toString(form.description,"").trim();
        check(description.length()<=200 && form.enabled!=null,"请检查角色说明和状态");
        Set<String> keys = StaffPermissions.validate(form.permissions);
        try {
            tx.executeWithoutResult(status -> {
                long role;
                if (id==null) {
                    db.update("INSERT INTO studio_role(name,description,enabled) VALUES(?,?,?)",title,description,form.enabled);
                    role = db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
                } else {
                    changed(db.update("UPDATE studio_role SET name=?,description=?,enabled=?,revision=revision+1 WHERE id=? AND revision=?",
                        title,description,form.enabled,id,form.revision));
                    role = id;
                    db.update("DELETE FROM studio_role_permission WHERE role_id=?",role);
                }
                for (String key : keys)
                    db.update("INSERT INTO studio_role_permission(role_id,permission) VALUES(?,?)",role,key);
                audit(actor,id==null?"创建角色":"更新角色",title,"#"+role+(form.enabled?" 启用 ":" 停用 ")+String.join(", ",keys));
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"角色名称已存在");
        }
    }

    @Override public void deleteRole(long id, long revision, String actor) {
        tx.executeWithoutResult(status -> {
            List<String> names = db.queryForList("SELECT name FROM studio_role WHERE id=? AND revision=? FOR UPDATE",
                String.class,id,revision);
            changed(names.size());
            check(db.queryForObject("SELECT COUNT(*) FROM studio_staff_role WHERE role_id=?",Integer.class,id)==0,
                "仍有员工绑定此角色，请先解除分配或停用角色");
            changed(db.update("DELETE FROM studio_role WHERE id=?",id));
            audit(actor,"删除角色",names.get(0),"#"+id);
        });
    }

    @Override public void saveStaff(Long id, StaffForm form, String actor) {
        String display = name(form.name,80);
        String username = Objects.toString(form.username,"").trim();
        String password = Objects.toString(form.password,"");
        check(username.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{2,63}") && !username.equalsIgnoreCase(administrator),
            "登录账号须为 3 至 64 位字母、数字或 _.@-，不可使用管理员账号");
        check((id!=null && password.isEmpty()) || (password.trim().length()>=10 && password.getBytes(StandardCharsets.UTF_8).length<=72),
            "密码至少 10 位且不超过 72 字节");
        check(form.enabled!=null && form.assignments!=null && SiteWorkspaceContext.sites().containsAll(form.assignments.keySet()),
            "请检查账号状态和站点范围");
        Set<Long> roles = new TreeSet<>();
        for (List<Long> values : form.assignments.values()) {
            check(values!=null && values.size()<=50 && !values.contains(null) &&
                new HashSet<>(values).size()==values.size(),"角色选择无效");
            roles.addAll(values);
        }
        check(!form.enabled || !roles.isEmpty(),"启用账号前请至少分配一个站点角色");
        String hash = password.isEmpty()?null:encoder.encode(password);
        try {
            tx.executeWithoutResult(status -> {
                check(db.queryForList("SELECT id FROM nova_ad_operator WHERE username=? FOR UPDATE",Long.class,username).isEmpty(),
                    "此登录账号已由投手使用");
                Map<Long,String> titles = new LinkedHashMap<>();
                boolean active = false;
                for (long role : roles) {
                    List<Map<String,Object>> rows = db.queryForList("SELECT name,enabled,revision FROM studio_role WHERE id=? FOR UPDATE",role);
                    check(!rows.isEmpty(),"角色不存在，请刷新后重试");
                    if (form.roleRevisions == null || !Objects.equals(form.roleRevisions.get(role), number(rows.get(0),"revision")))
                        throw new ResponseStatusException(HttpStatus.CONFLICT,"所选角色已变更，请刷新后重新确认权限");
                    titles.put(role,rows.get(0).get("name").toString());
                    active |= Boolean.TRUE.equals(rows.get(0).get("enabled"));
                }
                check(!form.enabled || active,"请至少分配一个启用中的角色，或先停用账号");
                long employee;
                if (id==null) {
                    db.update("INSERT INTO studio_staff(username,name,password_hash,enabled) VALUES(?,?,?,?)",username,display,hash,form.enabled);
                    employee=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
                } else {
                    changed(db.update("UPDATE studio_staff SET username=?,name=?,enabled=?,revision=revision+1 WHERE id=? AND revision=?",
                        username,display,form.enabled,id,form.revision));
                    employee=id;
                    if (hash!=null) db.update("UPDATE studio_staff SET password_hash=?,failed_attempts=0,locked_until=NULL WHERE id=?",hash,id);
                    db.update("DELETE FROM studio_staff_role WHERE staff_id=?",id);
                }
                StringBuilder detail = new StringBuilder("#"+employee+(form.enabled?" 启用":" 停用"));
                if (id!=null && hash!=null) detail.append(" · 重置密码");
                for (Map.Entry<String,List<Long>> entry : form.assignments.entrySet()) {
                    if (entry.getValue().isEmpty()) continue;
                    detail.append(" · ").append(entry.getKey());
                    for (long role : entry.getValue()) {
                        db.update("INSERT INTO studio_staff_role(staff_id,site,role_id) VALUES(?,?,?)",employee,entry.getKey(),role);
                        detail.append(" #").append(role).append(" ").append(titles.get(role));
                    }
                }
                audit(actor,id==null?"创建员工":"更新员工",username,detail.toString());
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"员工登录账号已存在");
        }
    }
}
