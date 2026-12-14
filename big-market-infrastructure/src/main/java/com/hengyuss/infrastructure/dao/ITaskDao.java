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

    /** 新增已经认领的任务，返回影响行数并回填自增ID。 */
    int insertClaimedTask(@Param("task") TaskPO task,
                          @Param("leaseSeconds") long leaseSeconds);

    List<TaskPO> queryNoSendMessageTaskList();

    /**
     * 使用状态、租约和最大尝试次数原子认领任务。
     *
     * @return 1 表示认领成功，0 表示任务已被其他执行者认领或当前不可处理
     */
    @DBRouter
    int claimTask(@Param("task") TaskPO task,
                  @Param("leaseSeconds") long leaseSeconds,
                  @Param("maxAttempts") int maxAttempts);

    /**
     * 只有当前 owner 才能把 processing 任务确认完成。
     *
     * @return 实际更新行数
     */
    @DBRouter
    int completeClaimedTask(TaskPO task);

    /**
     * 在调用方已经手工指定分库路由的前提下，批量完成任务。
     *
     * <p>这里不能再使用 {@link DBRouter}，因为一个批次包含多个 userId，
     * 注解路由无法从 List 中推导唯一分库。</p>
     */
    int completeClaimedTasks(@Param("tasks") List<TaskPO> tasks);

    /**
     * 只有当前 owner 才能记录本次处理失败；达到最大次数时转入 dead。
     *
     * @return 实际更新行数
     */
    @DBRouter
    int failClaimedTask(@Param("task") TaskPO task,
                        @Param("maxAttempts") int maxAttempts,
                        @Param("retryDelaySeconds") long retryDelaySeconds);

    /**
     * 查询已经超过最大尝试次数且租约过期的任务 ID。
     *
     * <p>使用普通一致性读，不使用 {@code FOR UPDATE}，避免在扫描过期任务时
     * 对二级索引范围加排他锁。</p>
     */
    List<Long> queryExpiredExhaustedTaskIdList(
            @Param("maxAttempts") int maxAttempts,
            @Param("limit") int limit);

    /**
     * 按主键把一条重试耗尽的过期任务转为 dead。
     *
     * <p>SQL 仍需重新校验状态、租约和尝试次数，防止查询 ID 后任务已被
     * 其他线程完成。</p>
     *
     * @return 实际更新行数
     */
    int markExpiredExhaustedTaskDead(
            @Param("id") Long id,
            @Param("maxAttempts") int maxAttempts,
            @Param("lastError") String lastError);

}
