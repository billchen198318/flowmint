package org.qifu.fm.domain.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.qifu.fm.mapper.FmSystemTaskExecutionMapper;
import org.qifu.fm.service.impl.FmSystemTaskExecutionServiceImpl;
import org.junit.jupiter.params.ParameterizedTest;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTaskParallelAddSignService;
import org.qifu.fm.service.IFmTaskParallelAddSignMemberService;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.mapper.TbSysMailHelperMapper;
import org.qifu.core.service.impl.SysMailHelperServiceImpl;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmNotification;
import org.qifu.fm.flowable.FmProcessCompletionService;
import org.qifu.fm.mapper.FmFormDataMapper;
import org.qifu.fm.mapper.FmNotificationMapper;
import org.qifu.fm.mapper.FmProcessInstanceMapper;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.impl.FmFormDataServiceImpl;
import org.qifu.fm.service.impl.FmNotificationServiceImpl;
import org.qifu.fm.service.impl.FmProcessInstanceServiceImpl;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

class FmNotificationCompletionRecoveryTest {

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Transactions {}

    @Test
    void duplicateKeyIsIgnoredOnlyIfTheSameTenantEventExists() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
        try (var keepAlive = source.getConnection(); var context = new AnnotationConfigApplicationContext()) {
            var jdbc = new JdbcTemplate(source);
            seed(jdbc, "unused");
            var tx = new TransactionTemplate(configure(source, context));
            jdbc.update("INSERT INTO fm_notification (OID,TENANT_ID,NOTIFICATION_ID) VALUES ('old','T','event')");
            var notifications = context.getBean(FmNotificationServiceImpl.class);
            var event = new FmNotification();
            event.setTenantId("T");
            event.setNotificationId("event");
            event.setOid("new");
            // Force the race loser path while retaining the actual locking read.
            var real = context.getBean(FmNotificationMapper.class);
            var raced = mock(FmNotificationMapper.class);
            when(raced.insertIfAbsent(event)).thenThrow(new DuplicateKeyException("concurrent winner"));
            when(raced.lockEventOid(event)).thenAnswer(call -> real.lockEventOid(event));
            var service = new FmNotificationServiceImpl(raced);
            assertEquals(Boolean.FALSE, tx.execute(status -> service.insertIfAbsent(event)));
            event.setTenantId("other");
            event.setOid("old");
            assertThrows(DuplicateKeyException.class, () -> notifications.insertIfAbsent(event));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
        }
    }

    @Test
    void twoSchedulersClaimOnceAndDeduplicateOverdueNotifications() throws Exception {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB;LOCK_TIMEOUT=10000";
        var first = new DriverManagerDataSource(url);
        var second = new DriverManagerDataSource(url);
        try (var keepAlive = first.getConnection(); var a = new AnnotationConfigApplicationContext();
                var b = new AnnotationConfigApplicationContext(); var pool = Executors.newFixedThreadPool(2)) {
            var jdbc = new JdbcTemplate(first);
            seed(jdbc, "unused");
            jdbc.execute("""
                    CREATE TABLE fm_system_task_execution (TENANT_ID VARCHAR, OID VARCHAR PRIMARY KEY,
                        STATUS VARCHAR, GENERATION INT, ATTEMPT_NO INT, LEASE_UNTIL TIMESTAMP, NEXT_ATTEMPT_AT TIMESTAMP)
                    """);
            jdbc.update("INSERT INTO fm_system_task_execution VALUES ('T','work','READY',0,0,NULL,NULL)");
            configure(first, a);
            configure(second, b);
            var barrier = new CyclicBarrier(2);
            var left = pool.submit(() -> claim(a, barrier));
            var right = pool.submit(() -> claim(b, barrier));
            assertEquals(1, left.get(15, TimeUnit.SECONDS) + right.get(15, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM fm_system_task_execution WHERE STATUS='RUNNING'
                        AND GENERATION=1 AND ATTEMPT_NO=1 AND LEASE_UNTIL IS NOT NULL
                    """, Integer.class));

            var completed = new AtomicInteger();
            var jobA = overdueJob(a, barrier, completed);
            var jobB = overdueJob(b, barrier, completed);
            for (int round = 0; round < 2; round++) {
                var scanA = pool.submit(jobA::notifyDeadlines);
                var scanB = pool.submit(jobB::notifyDeadlines);
                scanA.get(15, TimeUnit.SECONDS);
                scanB.get(15, TimeUnit.SECONDS);
                assertEquals(2 * (round + 1), completed.get(), "Both publishers must finish without an exception");
                assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
                assertEquals(List.of("EMAIL", "IN_APP"), jdbc.queryForList("""
                        SELECT CHANNEL_TYPE FROM fm_notification WHERE TENANT_ID='T' AND REFERENCE_ID='late'
                            AND EVENT_TYPE='TASK_OVERDUE' AND RECIPIENT_ACCOUNT='alice' ORDER BY CHANNEL_TYPE
                        """, String.class));
                assertEquals(List.of("alice@example.test"), jdbc.queryForList(
                        "SELECT MAIL_TO FROM tb_sys_mail_helper", String.class));
            }
        }
    }

    private int claim(AnnotationConfigApplicationContext context, CyclicBarrier barrier) throws Exception {
        var service = context.getBean(FmSystemTaskExecutionServiceImpl.class);
        barrier.await(10, TimeUnit.SECONDS);
        var now = new Date();
        return service.claim("T", "work", 0, now, new Date(now.getTime() + 60000));
    }

    private FmTaskDeadlineNotificationJob overdueJob(AnnotationConfigApplicationContext context,
            CyclicBarrier barrier, AtomicInteger completed) throws Exception {
        var tasks = mock(TaskService.class);
        var query = mock(TaskQuery.class, Answers.RETURNS_SELF);
        var task = mock(Task.class);
        when(tasks.createTaskQuery()).thenReturn(query);
        when(query.listPage(0, 500)).thenReturn(List.of(task));
        when(query.singleResult()).thenAnswer(call -> {
            barrier.await(10, TimeUnit.SECONDS);
            return task;
        });
        when(task.getId()).thenReturn("late");
        when(task.getDueDate()).thenReturn(new Date(1000));
        when(task.getTaskDefinitionKey()).thenReturn("review");
        when(task.getAssignee()).thenReturn("alice");
        when(tasks.getVariable("late", FmTaskAssignmentListener.VARIABLE_TENANT_ID)).thenReturn("T");
        when(tasks.getVariable("late", FmTaskAssignmentListener.VARIABLE_PROCESS_DEF_ID)).thenReturn("T54");
        when(tasks.getVariable("late", FmTaskAssignmentListener.VARIABLE_PROCESS_VERSION_NO)).thenReturn(1);
        var policies = mock(IFmTaskPolicyService.class);
        var policy = new FmTaskPolicy();
        policy.setTenantId("T");
        policy.setTaskDefKey("review");
        when(policies.findByVersion("T", "T54", 1)).thenReturn(List.of(policy));
        var real = context.getBean(FmNotificationPublisher.class);
        var publisher = mock(FmNotificationPublisher.class);
        when(publisher.taskDeadline(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            int inserted = real.taskDeadline(call.getArgument(0), call.getArgument(1), call.getArgument(2),
                    call.getArgument(3), call.getArgument(4), call.getArgument(5));
            completed.incrementAndGet();
            return inserted;
        });
        return new FmTaskDeadlineNotificationJob(tasks, policies, publisher,
                mock(IFmTaskParallelAddSignService.class), mock(IFmTaskParallelAddSignMemberService.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"proxy", "owner"})
    void failedLastMailRollsBackCompletionAndRetryIsIdempotent(String starter) throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
        try (var keepAlive = source.getConnection(); var context = new AnnotationConfigApplicationContext()) {
            var jdbc = new JdbcTemplate(source);
            seed(jdbc, starter);
            var manager = configure(source, context);
            var completion = context.getBean(FmProcessCompletionService.class);
            var publisher = context.getBean(FmNotificationPublisher.class);
            var tx = new TransactionTemplate(manager);
            var accounts = starter.equals("owner") ? List.of("owner") : List.of("owner", "proxy");
            var failure = assertThrows(DataIntegrityViolationException.class, () ->
                    tx.executeWithoutResult(status -> completion.complete("T", "P", new Date())));
            assertTrue(failure.getMostSpecificCause().getMessage().contains("FAIL_LAST_MAIL"));
            assertEquals("RUNNING", jdbc.queryForObject("SELECT INSTANCE_STATUS FROM fm_process_instance", String.class));
            assertEquals("SUBMITTED", jdbc.queryForObject("SELECT DATA_STATUS FROM fm_form_data", String.class));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM tb_sys_mail_helper", Integer.class));
            // Mail numbers are reserved in REQUIRES_NEW even when the outer transaction fails.
            assertEquals(accounts.size(), jdbc.queryForObject("SELECT SUM(CURRENT_NO) FROM tb_sys_mail_sequence", Integer.class));

            jdbc.execute("ALTER TABLE tb_sys_mail_helper DROP CONSTRAINT fail_last_mail");
            tx.executeWithoutResult(status -> completion.complete("T", "P", new Date()));
            assertEquals("COMPLETED", jdbc.queryForObject("SELECT INSTANCE_STATUS FROM fm_process_instance", String.class));
            assertEquals("COMPLETED", jdbc.queryForObject("SELECT DATA_STATUS FROM fm_form_data", String.class));
            assertDeliveries(jdbc, accounts);
            tx.executeWithoutResult(status -> completion.complete("T", "P", new Date()));
            tx.executeWithoutResult(status -> assertEquals(0, publisher.processStatusChanged(
                    "T", "P", "COMPLETED", List.of("owner", starter), "job", new Date())));
            assertDeliveries(jdbc, accounts);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deadlinesFollowReassignmentAndStopAtCompletion(boolean candidate) throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
        try (var keepAlive = source.getConnection(); var context = new AnnotationConfigApplicationContext()) {
            var jdbc = new JdbcTemplate(source);
            seed(jdbc, "unused");
            configure(source, context);
            var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                    .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
            try {
                engine.getRepositoryService().createDeployment().addString("deadline.bpmn20.xml", """
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="FlowMint">
                          <process id="T50" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="enter" sourceRef="start" targetRef="review"/>
                            <userTask id="review" name="Review"/>
                            <sequenceFlow id="finish" sourceRef="review" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """).deploy();
                var tasks = engine.getTaskService();
                var process = engine.getRuntimeService().startProcessInstanceByKey("T50", Map.of(
                        FmTaskAssignmentListener.VARIABLE_TENANT_ID, "T",
                        FmTaskAssignmentListener.VARIABLE_PROCESS_DEF_ID, "T50",
                        FmTaskAssignmentListener.VARIABLE_PROCESS_VERSION_NO, 1));
                var id = tasks.createTaskQuery().processInstanceId(process.getId()).singleResult().getId();
                tasks.setAssignee(id, "alice");
                tasks.setDueDate(id, new Date(System.currentTimeMillis() + 1800000));
                var policy = new FmTaskPolicy();
                policy.setTenantId("T");
                policy.setTaskDefKey("review");
                policy.setReminderBeforeHours(1);
                var policies = mock(IFmTaskPolicyService.class);
                var job = new FmTaskDeadlineNotificationJob(tasks, policies,
                        context.getBean(FmNotificationPublisher.class), mock(IFmTaskParallelAddSignService.class),
                        mock(IFmTaskParallelAddSignMemberService.class));
                // Change the live task after the page was read but before publication.
                when(policies.findByVersion("T", "T50", 1)).thenAnswer(call -> {
                    tasks.setDueDate(id, new Date(System.currentTimeMillis() + 7200000));
                    return List.of(policy);
                }).thenAnswer(call -> {
                    if (candidate) {
                        tasks.setAssignee(id, null);
                        tasks.addCandidateUser(id, "bob");
                    } else {
                        tasks.setAssignee(id, "bob");
                    }
                    return List.of(policy);
                }).thenReturn(List.of(policy));
                job.notifyDeadlines();
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
                tasks.setDueDate(id, new Date(System.currentTimeMillis() + 1800000));
                long start = System.currentTimeMillis();
                job.notifyDeadlines();
                long sent = System.currentTimeMillis();
                job.notifyDeadlines();
                assertEquals(List.of("bob@example.test"), jdbc.queryForList(
                        "SELECT MAIL_TO FROM tb_sys_mail_helper", String.class));
                assertEvent(jdbc, id, "TASK_DUE_SOON", "bob", start, sent);

                tasks.setDueDate(id, new Date(System.currentTimeMillis() - 60000));
                tasks.setAssignee(id, "carol");
                start = System.currentTimeMillis();
                job.notifyDeadlines();
                sent = System.currentTimeMillis();
                job.notifyDeadlines();
                assertEvent(jdbc, id, "TASK_OVERDUE", "carol", start, sent);
                tasks.setAssignee(id, "dave");
                when(policies.findByVersion("T", "T50", 1)).thenAnswer(call -> {
                    tasks.complete(id);
                    return List.of(policy);
                });
                job.notifyDeadlines();
                job.notifyDeadlines();
                assertEquals(0, tasks.createTaskQuery().taskId(id).count());
                assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
                assertEquals(List.of("bob@example.test", "carol@example.test"), jdbc.queryForList(
                        "SELECT MAIL_TO FROM tb_sys_mail_helper ORDER BY MAIL_TO", String.class));
            } finally {
                engine.close();
            }
        }
    }

    private void assertEvent(JdbcTemplate jdbc, String id, String type, String recipient, long start, long end) {
        var time = jdbc.queryForObject("""
                SELECT SENT_DATE FROM fm_notification WHERE TENANT_ID='T' AND REFERENCE_ID=?
                    AND EVENT_TYPE=? AND CHANNEL_TYPE='IN_APP' AND RECIPIENT_ACCOUNT=? AND SENT_DATE=CDATE
                """, java.sql.Timestamp.class, id, type, recipient);
        assertTrue(time.getTime() >= start && time.getTime() <= end);
        assertEquals(time, jdbc.queryForObject("""
                SELECT CDATE FROM fm_notification WHERE TENANT_ID='T' AND REFERENCE_ID=?
                    AND EVENT_TYPE=? AND CHANNEL_TYPE='EMAIL' AND RECIPIENT_ACCOUNT=?
                """, java.sql.Timestamp.class, id, type, recipient));
    }

    private DataSourceTransactionManager configure(DriverManagerDataSource source,
            AnnotationConfigApplicationContext context) throws Exception {
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmSystemTaskExecutionMapper.xml"),
                new ClassPathResource("org/qifu/core/mapper/TbSysMailHelperMapper.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmFormDataMapper.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmProcessInstanceMapper.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmNotificationMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var manager = new DataSourceTransactionManager(source);
        context.register(Transactions.class);
        context.registerBean(FmSystemTaskExecutionServiceImpl.class,
                () -> new FmSystemTaskExecutionServiceImpl(session.getMapper(FmSystemTaskExecutionMapper.class)));
        context.registerBean(DataSourceTransactionManager.class, () -> manager);
        context.registerBean(SysMailHelperServiceImpl.class,
                () -> new SysMailHelperServiceImpl(session.getMapper(TbSysMailHelperMapper.class)));
        context.registerBean(FmNotificationMapper.class, () -> session.getMapper(FmNotificationMapper.class));
        context.registerBean(FmNotificationServiceImpl.class,
                () -> new FmNotificationServiceImpl(context.getBean(FmNotificationMapper.class)));
        context.registerBean(FmProcessInstanceServiceImpl.class,
                () -> new FmProcessInstanceServiceImpl(session.getMapper(FmProcessInstanceMapper.class)));
        context.registerBean(FmFormDataServiceImpl.class,
                () -> new FmFormDataServiceImpl(session.getMapper(FmFormDataMapper.class)));
        var employees = mock(IFmEmployeeService.class);
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            var employee = new FmEmployee();
            employee.setEmail(params.get("account") + "@example.test");
            var result = new DefaultResult<List<FmEmployee>>();
            result.setValue(List.of(employee));
            return result;
        });
        context.registerBean(FmNotificationPublisher.class, () -> {
            var notifications = context.getBean(FmNotificationServiceImpl.class);
            var outbox = new FmNotificationMailOutbox(employees, notifications,
                    context.getBean(SysMailHelperServiceImpl.class), () -> "sender@example.test");
            var templates = mock(FmNotificationTemplateCatalog.class);
            when(templates.render(any(), any(), any()))
                    .thenReturn(new FmNotificationTemplateCatalog.TemplateText("done", "completed"));
            return new FmNotificationPublisher(notifications, outbox, templates);
        });
        context.register(FmProcessCompletionService.class);
        context.refresh();
        return manager;
    }

    private void assertDeliveries(JdbcTemplate jdbc, List<String> accounts) {
        assertEquals(accounts.size() * 2, jdbc.queryForObject("SELECT COUNT(*) FROM fm_notification", Integer.class));
        assertEquals(accounts.size(), jdbc.queryForObject("SELECT COUNT(*) FROM tb_sys_mail_helper", Integer.class));
        assertEquals(accounts, jdbc.queryForList("""
                SELECT RECIPIENT_ACCOUNT FROM fm_notification
                 WHERE TENANT_ID='T' AND REFERENCE_ID='P' AND EVENT_TYPE='PROCESS_COMPLETED'
                   AND CHANNEL_TYPE='IN_APP' AND DELIVERY_STATUS='SENT' ORDER BY RECIPIENT_ACCOUNT
                """, String.class));
        assertEquals(accounts, jdbc.queryForList("""
                SELECT n.RECIPIENT_ACCOUNT FROM fm_notification n
                  JOIN tb_sys_mail_helper m ON n.PROVIDER_MESSAGE_ID=m.MAIL_ID
                 WHERE n.TENANT_ID='T' AND n.REFERENCE_ID='P' AND n.EVENT_TYPE='PROCESS_COMPLETED'
                   AND n.CHANNEL_TYPE='EMAIL' AND n.DELIVERY_STATUS='PENDING'
                   AND m.MAIL_TO=CONCAT(n.RECIPIENT_ACCOUNT, '@example.test') AND m.SUCCESS_FLAG='N'
                 ORDER BY n.RECIPIENT_ACCOUNT
                """, String.class));
    }

    private void seed(JdbcTemplate jdbc, String starter) {
        jdbc.execute("""
                CREATE TABLE fm_process_instance (TENANT_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                    FORM_DATA_ID VARCHAR, INITIATOR_ACCOUNT VARCHAR, INSTANCE_STATUS VARCHAR,
                    END_DATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                """);
        jdbc.update("INSERT INTO fm_process_instance VALUES ('T','P','F',?,'RUNNING',NULL,NULL,NULL)", starter);
        jdbc.execute("""
                CREATE TABLE fm_form_data (OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR,
                    OWNER_ACCOUNT VARCHAR, REVISION_NO INT, LOCK_VERSION INT, DATA_CONTENT VARCHAR,
                    DATA_STATUS VARCHAR, UUSERID VARCHAR, UDATE TIMESTAMP)
                """);
        jdbc.update("INSERT INTO fm_form_data VALUES ('row','T','F','owner',2,1,'{}','SUBMITTED',NULL,NULL)");
        jdbc.execute("""
                CREATE TABLE fm_notification (OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, NOTIFICATION_ID VARCHAR,
                    RECIPIENT_ACCOUNT VARCHAR, CHANNEL_TYPE VARCHAR, EVENT_TYPE VARCHAR, SUBJECT VARCHAR,
                    CONTENT_TEXT VARCHAR, REFERENCE_TYPE VARCHAR, REFERENCE_ID VARCHAR, DELIVERY_STATUS VARCHAR,
                    RETRY_COUNT INT, SENT_DATE TIMESTAMP, PROVIDER_MESSAGE_ID VARCHAR, CUSERID VARCHAR,
                    CDATE TIMESTAMP, UNIQUE(TENANT_ID, NOTIFICATION_ID))
                """);
        jdbc.execute("CREATE TABLE tb_sys_mail_sequence (MAIL_DATE VARCHAR PRIMARY KEY, CURRENT_NO INT)");
        jdbc.execute("""
                CREATE TABLE tb_sys_mail_helper (OID VARCHAR, MAIL_ID VARCHAR PRIMARY KEY, SUBJECT VARCHAR,
                    TEXT BLOB, MAIL_FROM VARCHAR, MAIL_TO VARCHAR, SUCCESS_FLAG VARCHAR, RETAIN_FLAG VARCHAR,
                    CUSERID VARCHAR, CDATE TIMESTAMP)
                """);
        jdbc.execute("ALTER TABLE tb_sys_mail_helper ADD CONSTRAINT fail_last_mail CHECK (MAIL_TO <> '"
                + starter + "@example.test')");
    }
}
