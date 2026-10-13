package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import com.hengyuss.infrastructure.dao.po.TaskPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 消息发送任务数据访问接口。
 */
@Mapper
public interface ITaskDao {

    TaskPO queryByPrimaryId(@Param("id") Long id);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(TaskPO po);

    @DBRouter
    void updateTaskSendMessageCompleted(TaskPO task);

    @DBRouter
    void updateTaskSendMessageFail(TaskPO task);

    List<TaskPO> queryNoSendMessageTaskList();
}
