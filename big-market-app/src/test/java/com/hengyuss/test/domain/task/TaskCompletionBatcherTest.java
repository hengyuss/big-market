package com.hengyuss.test.domain.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.repository.ITaskRepository;
import com.hengyuss.domain.task.service.TaskCompletionBatcher;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

public class TaskCompletionBatcherTest {

    @Test
    public void shouldFlushConfirmCompletionsAsOneBatch() {
        ITaskRepository repository = mock(ITaskRepository.class);
        TaskCompletionBatcher batcher = newBatcher(repository);
        when(repository.completeClaimedTasks(anyList())).thenReturn(2);

        assertTrue(batcher.offer(newTask(2L, "user-2", "owner-2")));
        assertTrue(batcher.offer(newTask(1L, "user-1", "owner-1")));

        ReflectionTestUtils.invokeMethod(batcher, "flushSafely");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TaskEntity>> captor =
            ArgumentCaptor.forClass(List.class);
        verify(repository).completeClaimedTasks(captor.capture());
        assertEquals(2, captor.getValue().size());

        batcher.stop();
    }

    @Test
    public void shouldRequeueBatchAfterDatabaseFailure() {
        ITaskRepository repository = mock(ITaskRepository.class);
        TaskCompletionBatcher batcher = newBatcher(repository);
        when(repository.completeClaimedTasks(anyList()))
            .thenThrow(new IllegalStateException("database unavailable"))
            .thenReturn(1);

        assertTrue(batcher.offer(newTask(3L, "user-3", "owner-3")));

        ReflectionTestUtils.invokeMethod(batcher, "flushSafely");
        ReflectionTestUtils.setField(batcher, "retryNotBeforeMs", 0L);
        ReflectionTestUtils.invokeMethod(batcher, "flushSafely");

        verify(repository, times(2)).completeClaimedTasks(anyList());
        batcher.stop();
    }

    private TaskCompletionBatcher newBatcher(
        ITaskRepository repository) {
        TaskCompletionBatcher batcher = new TaskCompletionBatcher();
        ReflectionTestUtils.setField(
            batcher,
            "taskRepository",
            repository);
        ReflectionTestUtils.setField(batcher, "enabled", true);
        ReflectionTestUtils.setField(batcher, "batchSize", 10);
        ReflectionTestUtils.setField(
            batcher,
            "flushIntervalMs",
            60000L);
        ReflectionTestUtils.setField(batcher, "bufferCapacity", 100);
        ReflectionTestUtils.setField(batcher, "retryDelayMs", 1000L);
        ReflectionTestUtils.setField(
            batcher,
            "shutdownTimeoutMs",
            1000L);
        batcher.start();
        return batcher;
    }

    private TaskEntity newTask(
        Long id,
        String userId,
        String ownerToken) {
        TaskEntity taskEntity = new TaskEntity();
        taskEntity.setId(id);
        taskEntity.setUserId(userId);
        taskEntity.setMessageId("message-" + id);
        taskEntity.setOwnerToken(ownerToken);
        return taskEntity;
    }
}
