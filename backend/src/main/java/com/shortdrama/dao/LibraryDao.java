package com.shortdrama.dao;
import java.util.*;
import org.apache.ibatis.annotations.*;
/**
 * 用户、收藏与进度的数据访问接口。
 * SQL 定义位于 resources/mapper/LibraryDao.xml；参数通过 #{...} 绑定。
 * 所有个人数据查询和修改都应传入已验证的 Google subject。
 */
@Mapper
public interface LibraryDao {
    /**
     * 按 subject 新增或更新 nova_user 中的资料，不以可能变化的邮箱作为主键。
     */
    void saveUser(@Param("subject") String subject, @Param("name") String name, @Param("email") String email, @Param("avatar") String avatar);
    /** 查询账户状态，禁用用户不能继续建立登录会话。 */
    String userStatus(@Param("subject") String subject);
    /** 查询本站保存的昵称和资料，保留管理员对昵称的修改。 */
    Map<String, String> userProfile(@Param("subject") String subject);
    /**
     * 读取该账户的收藏短剧 ID，按收藏时间降序排列。
     */
    List<Integer> favorites(@Param("subject") String subject);
    /**
     * 写入 nova_favorite；重复的用户和短剧组合不会创建额外记录。
     */
    void addFavorite(@Param("subject") String subject, @Param("id") int id);
    /**
     * 仅删除指定账户与指定短剧匹配的收藏记录。
     */
    void removeFavorite(@Param("subject") String subject, @Param("id") int id);
    /**
     * 读取 nova_progress，并将 SQL 列名转换为前端使用的 dramaId、episode 和 seconds。
     */
    List<Map<String, Object>> progress(@Param("subject") String subject);
    /**
     * 新增或覆盖用户在某部短剧中的进度，同时更新最后观看时间。
     */
    void saveProgress(@Param("subject") String subject, @Param("id") int id, @Param("episode") int episode, @Param("seconds") double seconds);
}
