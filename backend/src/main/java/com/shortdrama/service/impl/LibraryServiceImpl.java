package com.shortdrama.service.impl;
import java.util.*;
import com.shortdrama.dao.LibraryDao;
import com.shortdrama.service.LibraryService;
import com.shortdrama.service.TrafficService;
import com.shortdrama.service.AccountIdentityService;
import com.shortdrama.utils.BillingSites;
import org.springframework.context.annotation.Lazy;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/**
 * 个人片库服务实现，通过 LibraryDao 的 XML SQL 操作 MySQL。
 * 类级事务应用于各个公开服务方法；查询和写入均按 Google subject 限定账户。
 */
@Service
@Transactional
public class LibraryServiceImpl implements LibraryService {
    private final LibraryDao dao;
    private final TrafficService traffic;
    private final AccountIdentityService identity;
    /**
     * 注入用户、收藏与观看进度的数据访问接口。
     */
    public LibraryServiceImpl(LibraryDao dao,TrafficService traffic,@Lazy AccountIdentityService identity) { this.dao = dao; this.traffic=traffic; this.identity=identity; }
    /**
     * 根据 Google sub 新增或更新本地用户。
     * 缺失的姓名使用默认展示名，邮箱和头像使用空字符串，避免返回空值。
     */
    public Map<String, String> user(OidcUser principal) {
        String existingStatus = dao.userStatus(principal.getSubject());
        if ("DISABLED".equals(existingStatus)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账户已被管理员禁用");
        String name = Objects.toString(principal.getFullName(), "NOVA 观众");
        String email = Objects.toString(principal.getEmail(), "");
        String avatar = Objects.toString(principal.getPicture(), "");
        dao.saveUser(principal.getSubject(), name, email, avatar);
        // 已验证的 Google 用户首次落库才计注册，与用户持久化共享事务。
        if (BillingSites.guestEntitlementsEnabled() && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes) {
            String host=((ServletRequestAttributes)RequestContextHolder.getRequestAttributes()).getRequest().getServerName();
            // The central OAuth callback has no GLOWS cookies. Bind once on the storefront request.
            if (BillingSites.GLOWS.equals(BillingSites.current()) && !BillingSites.GLOWS.equalsIgnoreCase(host.replaceFirst("(?i)^www\\.",""))) return dao.userProfile(principal.getSubject());
            identity.claimGuest(principal.getSubject());
        }
        traffic.bindUser(principal.getSubject(),existingStatus==null);
        return dao.userProfile(principal.getSubject());
    }
    /**
     * 读取指定账户的收藏 ID 列表。
     */
    public List<Integer> favorites(String subject) { checkStatus(subject); return dao.favorites(subject); }
    /**
     * 按目标状态添加或删除收藏；添加操作通过唯一键与 SQL upsert 保持幂等。
     */
    public void favorite(String subject, int id, boolean enabled) { checkStatus(subject); if (enabled) dao.addFavorite(subject,id); else dao.removeFavorite(subject,id); }
    /**
     * 读取指定账户的观看进度列表。
     */
    public List<Map<String, Object>> progress(String subject) { checkStatus(subject); return dao.progress(subject); }
    /**
     * 按用户和短剧组合键保存最新观看位置，具体新增或覆盖行为由 XML SQL 实现。
     */
    public void progress(String subject, int id, int episode, double seconds) { checkStatus(subject); dao.saveProgress(subject,id,episode,seconds); }
    /** 每次个人数据请求都校验状态，禁用已登录用户也会立即生效。 */
    private void checkStatus(String subject) {
        if ("DISABLED".equals(dao.userStatus(subject)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账户已被管理员禁用");
    }
}
