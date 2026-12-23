package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.task.api.DelegationState;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FmSequentialAddSignEngineTest {

    @Test
    void completionReturnsToTheInitiatorOfEachRoundAfterTransfer() {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:fm-sequential-add-sign;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
        try {
            var tasks = engine.getTaskService();
            var logic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
            ReflectionTestUtils.setField(logic, "taskService", tasks);
            var task = tasks.newTask();
            tasks.saveTask(task);
            String id = task.getId();
            tasks.addCandidateUser(id, "alice");
            logic.startSequentialAddSign(task, "alice", "bob");
            assertEquals("bob", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());
            tasks.resolveTask(id);
            assertEquals("alice", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());

            tasks.deleteCandidateUser(id, "alice");
            tasks.setAssignee(id, "carol");
            var transferred = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("alice", transferred.getOwner());
            logic.startSequentialAddSign(transferred, "carol", "david");
            var pending = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("carol", pending.getOwner());
            assertEquals("david", pending.getAssignee());
            assertEquals(DelegationState.PENDING, pending.getDelegationState());
            tasks.resolveTask(id);
            assertEquals("carol", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());
            assertEquals(0L, tasks.createTaskQuery().taskId(id).taskCandidateOrAssigned("alice").count());
        } finally {
            engine.close();
        }
    }
}
