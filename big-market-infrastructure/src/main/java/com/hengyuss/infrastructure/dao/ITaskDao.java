package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.TaskPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 消息发送任务数据访问接口。
 */
@Mapper
public interface ITaskDao {

    TaskPO queryByPrimaryId(@Param("id") Long id);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(TaskPO po);

}
