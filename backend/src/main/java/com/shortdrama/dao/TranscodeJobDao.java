package com.shortdrama.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shortdrama.entity.TranscodeJobEntity;
import org.apache.ibatis.annotations.Mapper;

/** 转码任务 Mapper。 */
@Mapper
public interface TranscodeJobDao extends BaseMapper<TranscodeJobEntity> {}
