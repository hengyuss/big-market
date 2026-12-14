package com.hengyuss.test.infrastructure;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.infrastructure.dao.ITaskDao;
import com.hengyuss.infrastructure.dao.po.TaskPO;
import com.hengyuss.infrastructure.repository.TaskRepository;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

public class TaskRepositoryTest {

    @Test
    public void shouldGroupBatchByDatabaseAndSortByTaskId() {
        ITaskDao taskDao = mock(ITaskDao.class);
        IDBRouterStrategy dbRouter = mock(IDBRouterStrategy.class);
        TaskRepository repository = new TaskRepository();
        ReflectionTestUtils.setField(repository, "taskDao", taskDao);
        ReflectionTestUtils.setField(repository, "dbRouter", dbRouter);

        when(dbRouter.dbCount()).thenReturn(2);
        when(dbRouter.tbCount()).thenReturn(4);
        when(taskDao.completeClaimedTasks(anyList()))
            .thenAnswer(invocation -> {
                List<?> tasks = invocation.getArgument(0);
                return tasks.size();
            });

        int completed = repository.completeClaimedTasks(Arrays.asList(
            newTask(3L, "user-0", "owner-3"),
            newTask(2L, "user-2", "owner-2"),
            newTask(1L, "user-3", "owner-1")));

        assertEquals(3, completed);
        verify(dbRouter).setDBKey(2);
        verify(dbRouter).setDBKey(1);
        verify(dbRouter, times(2)).setTBKey(0);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TaskPO>> captor =
            ArgumentCaptor.forClass(List.class);
        verify(taskDao, times(2)).completeClaimedTasks(captor.capture());

        List<List<TaskPO>> routedBatches = captor.getAllValues();
        assertEquals(1, routedBatches.get(0).size());
        assertEquals("user-0", routedBatches.get(0).get(0).getUserId());
        assertEquals(Long.valueOf(1L), routedBatches.get(1).get(0).getId());
        assertEquals(Long.valueOf(2L), routedBatches.get(1).get(1).getId());
    }

    private TaskEntity newTask(
        Long id,
        String userId,
        String ownerToken) {
        TaskEntity taskEntity = new TaskEntity();
        taskEntity.setId(id);
        taskEntity.setUserId(userId);
        taskEntity.setOwnerToken(ownerToken);
        return taskEntity;
    }
}
