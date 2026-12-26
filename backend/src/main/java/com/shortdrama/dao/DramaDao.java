package com.shortdrama.dao;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shortdrama.entity.DramaEntity;
import org.apache.ibatis.annotations.Mapper;
/**
 * 短剧表 nova_drama 的 MyBatis-Plus Mapper。
 * 继承 BaseMapper 获取主键查询及条件查询等基础数据库操作。
 */
@Mapper public interface DramaDao extends BaseMapper<DramaEntity> {}
