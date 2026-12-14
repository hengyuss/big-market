package com.hengyuss.test.domain.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.repository.ITaskRepository;
import com.hengyuss.domain.task.service.TaskCompletionBatcher;
import com.hengyuss.domain.task.service.TaskService;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class TaskServiceTest {

    @Test
    public void shouldInsertNewTaskAsClaimedAndPublishWithoutSecondClaim() {
        ITaskRepository repository = mock(ITaskRepository.class);
        TaskCompletionBatcher batcher = mock(TaskCompletionBatcher.class);
        TaskService service = newTaskService(repository, batcher);
        TaskEntity task = newTask();

        when(repository.insertClaimedTask(any(TaskEntity.class), eq(30L)))
            .thenAnswer(invocation -> {
                TaskEntity inserted = invocation.getArgument(0);
                inserted.setId(100L);
                return 1;
            });
        when(batcher.offer(task)).thenReturn(true);

        service.createClaimedTask(task);
        service.publishClaimedTask(task);

        assertEquals(Long.valueOf(100L), task.getId());
        assertEquals("processing", task.getState());
        assertEquals(Integer.valueOf(1), task.getAttemptCount());
        assertNotNull(task.getOwnerToken());
        verify(repository).insertClaimedTask(task, 30L);
        verify(repository, never()).claimTask(any(TaskEntity.class), eq(30L), eq(3));
        verify(repository).sendMessage(task);
        verify(batcher).offer(task);
        verify(repository, never()).completeClaimedTask(task);
    }

    @Test
    public void shouldStillClaimRecoveredTaskBeforePublishing() {
        ITaskRepository repository = mock(ITaskRepository.class);
        TaskCompletionBatcher batcher = mock(TaskCompletionBatcher.class);
        TaskService service = newTaskService(repository, batcher);
        TaskEntity task = newTask();
        task.setId(101L);
        task.setState("fail");
        task.setAttemptCount(1);

        when(repository.claimTask(task, 30L, 3)).thenReturn(1);
        when(batcher.offer(task)).thenReturn(true);

        service.processTask(task);

        assertEquals(Integer.valueOf(2), task.getAttemptCount());
        verify(repository).claimTask(task, 30L, 3);
        verify(repository).sendMessage(task);
        verify(batcher).offer(task);
        verify(repository, never()).completeClaimedTask(task);
    }

    @Test
    public void shouldFallbackToSingleUpdateWhenBatchBufferRejects() {
        ITaskRepository repository = mock(ITaskRepository.class);
        TaskCompletionBatcher batcher = mock(TaskCompletionBatcher.class);
        TaskService service = newTaskService(repository, batcher);
        TaskEntity task = newTask();
        task.setId(102L);
        task.setState("processing");
        task.setOwnerToken("test-owner");
        task.setAttemptCount(1);

        when(batcher.offer(task)).thenReturn(false);
        when(repository.completeClaimedTask(task)).thenReturn(1);

        service.publishClaimedTask(task);

        verify(repository).sendMessage(task);
        verify(batcher).offer(task);
        verify(repository).completeClaimedTask(task);
    }

    private TaskService newTaskService(
        ITaskRepository repository,
        TaskCompletionBatcher batcher) {
        TaskService service = new TaskService();
        ReflectionTestUtils.setField(service, "taskRepository", repository);
        ReflectionTestUtils.setField(
            service,
            "taskCompletionBatcher",
            batcher);
        ReflectionTestUtils.setField(service, "instanceId", "test-instance");
        ReflectionTestUtils.setField(service, "leaseSeconds", 30L);
        ReflectionTestUtils.setField(service, "maxAttempts", 3);
        ReflectionTestUtils.setField(service, "retryBaseSeconds", 10L);
        ReflectionTestUtils.setField(service, "retryMaxSeconds", 300L);
        return service;
    }

    private TaskEntity newTask() {
        TaskEntity task = new TaskEntity();
        task.setUserId("test-user");
        task.setTopic("send_award");
        task.setMessageId("12345678901");
        task.setMessage("{\"id\":\"12345678901\"}");
        return task;
    }
}
