package com.shortdrama.dao;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shortdrama.entity.EpisodeEntity;
import org.apache.ibatis.annotations.Mapper;
/**
 * 剧集表 nova_episode 的 MyBatis-Plus Mapper。
 * 业务层通过 drama_id 和 number 联合定位短剧中的某一集。
 */
@Mapper public interface EpisodeDao extends BaseMapper<EpisodeEntity> {}
