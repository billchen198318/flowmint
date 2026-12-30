package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.flowable.engine.TaskService;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormSnapshot;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessDef;
import org.qifu.fm.entity.FmTenant;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.logic.IFmParallelAddSignRuntimeLogicService;
import org.qifu.fm.mapper.FmProcessInstanceMapper;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormDefService;
import org.qifu.fm.service.IFmFormSnapshotService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessDefService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.qifu.fm.service.IFmTenantService;
import org.qifu.fm.service.impl.FmProcessInstanceServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import tools.jackson.databind.ObjectMapper;

class FmHistoryMonitorBoundaryTest {
    @Test
    void operationsRoleDoesNotConferPersonalHistoryAndParticipationDoesNotConferOperations() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class)) {
            seed(new JdbcTemplate(source));
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmProcessInstanceMapper.xml"));
            var processes = new FmProcessInstanceServiceImpl(
                    new SqlSessionTemplate(factory.getObject()).getMapper(FmProcessInstanceMapper.class));
            var tenants = mock(IFmTenantService.class);
            var tenant = new FmTenant();
            tenant.setTenantId("T");
            tenant.setStatus("ACTIVE");
            var other = new FmTenant();
            other.setTenantId("OTHER");
            other.setStatus("ACTIVE");
            when(tenants.selectListByParams(anyMap())).thenReturn(result(List.of(tenant, other)));
            var accounts = mock(IFmTenantAccountService.class);
            var member = new FmTenantAccount();
            member.setTenantId("T");
            member.setStatus("ACTIVE");
            when(accounts.selectListByParams(anyMap())).thenAnswer(call -> {
                Map<String, Object> p = call.getArgument(0);
                return result("T".equals(p.getOrDefault("tenantId", "T")) ? List.of(member) : List.of());
            });
            var forms = mock(IFmFormDataService.class);
            var form = new FmFormData();
            form.setFormId("form");
            form.setFormVersionNo(1);
            form.setOwnerAccount("owner");
            form.setDataContent("{}");
            when(forms.selectListByParams(anyMap())).thenReturn(result(List.of(form)));
            var defs = mock(IFmProcessDefService.class);
            when(defs.selectListByParams(anyMap())).thenReturn(result(List.of(new FmProcessDef())));
            var formDefs = mock(IFmFormDefService.class);
            when(formDefs.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormDef())));
            var versions = mock(IFmFormVersionService.class);
            when(versions.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormVersion())));
            var actions = mock(IFmTaskActionService.class);
            when(actions.selectListByParams(anyMap(), eq("ACTION_DATE"), eq("ASC"))).thenReturn(result(List.of()));
            var snapshots = mock(IFmFormSnapshotService.class);
            var snapshot = new FmFormSnapshot();
            snapshot.setDataContent("{\"amount\":100}");
            when(snapshots.selectListByParams(anyMap(), eq("SNAPSHOT_DATE"), eq("ASC")))
                    .thenReturn(result(List.of(snapshot)));
            var parallel = mock(IFmParallelAddSignRuntimeLogicService.class);
            when(parallel.processDetails("T", "P")).thenReturn(result(List.of()));
            var tasks = mock(TaskService.class);
            when(tasks.createTaskQuery()).thenReturn(mock(TaskQuery.class, Mockito.RETURNS_SELF));
            var mapper = new ObjectMapper();
            var tracking = new FmRequestTrackingLogicServiceImpl(tasks, null, null, accounts,
                    new FmTenantStatusGuard(tenants), processes, defs, null, forms, null, formDefs, versions,
                    actions, snapshots, null, null, null, parallel, mapper, null, null);
            var history = new FmUserProcessHistoryLogicServiceImpl(
                    new FmTenantAccessGuard(accounts, tenants), processes, tracking, tasks);
            var monitor = new FmProcessMonitorLogicServiceImpl(tasks, processes, defs, forms, actions,
                    snapshots, null, null, accounts, parallel, mapper);
            var user = mock(User.class);
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            for (String account : List.of("owner", "signer", "outsider", "operator")) {
                when(user.getUsername()).thenReturn(account);
                boolean operator = account.equals("operator");
                users.when(() -> UserUtils.hasRole("FLOWMINT_OPERATIONS")).thenReturn(operator);
                var page = history.findPage("T", null).getValue();
                if (account.equals("owner") || account.equals("signer")) {
                    assertEquals(1, page.totalCount());
                    assertEquals(account.equals("owner") ? List.of("APPLICANT", "STARTER") : List.of("APPROVER"),
                            page.items().getFirst().relations());
                    assertEquals(100, history.load("T", "P").getValue().snapshots().getFirst().formData().get("amount"));
                } else {
                    assertEquals(0, page.totalCount());
                    assertEquals(List.of(), page.items());
                    assertThrows(ServiceException.class, () -> history.load("T", "P"));
                }
                if (operator) {
                    var monitored = monitor.find("T", null).getValue();
                    assertEquals(1, monitored.totalCount());
                    assertEquals("P", monitored.items().getFirst().processInstanceId());
                    var detail = monitor.load("T", "P").getValue();
                    assertEquals("P", detail.process().processInstanceId());
                    assertEquals(100, detail.snapshots().getFirst().formData().get("amount"));
                } else {
                    assertThrows(ServiceException.class, () -> monitor.find("T", null));
                    assertThrows(ServiceException.class, () -> monitor.load("T", "P"));
                    assertThrows(ServiceException.class, () -> monitor.report("T", null));
                }
                assertThrows(ServiceException.class, () -> history.findPage("OTHER", null));
                assertThrows(ServiceException.class, () -> history.load("OTHER", "P"));
                assertThrows(ServiceException.class, () -> monitor.find("OTHER", null));
                assertThrows(ServiceException.class, () -> monitor.load("OTHER", "P"));
            }
            member.setEffectiveTo(new Date(0));
            assertThrows(ServiceException.class, () -> monitor.find("T", null));
            assertThrows(ServiceException.class, () -> monitor.load("T", "P"));
            assertThrows(ServiceException.class, () -> monitor.report("T", null));
        }
    }

    private void seed(JdbcTemplate jdbc) {
        jdbc.execute("""
                CREATE TABLE fm_process_instance (OID VARCHAR, TENANT_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                    PROCESS_DEF_ID VARCHAR, PROCESS_VERSION_NO INT, FLOWABLE_PROCESS_DEF_ID VARCHAR,
                    BUSINESS_KEY VARCHAR, DOCUMENT_NUMBER VARCHAR, FORM_DATA_ID VARCHAR, INITIATOR_ACCOUNT VARCHAR,
                    INITIATOR_ORG_UNIT_ID VARCHAR, INSTANCE_STATUS VARCHAR, START_DATE TIMESTAMP, END_DATE TIMESTAMP,
                    CUSERID VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO fm_process_instance (TENANT_ID,PROCESS_INSTANCE_ID,PROCESS_DEF_ID,PROCESS_VERSION_NO,
                    FORM_DATA_ID,INITIATOR_ACCOUNT,INSTANCE_STATUS,START_DATE,END_DATE)
                VALUES ('T','P','def',1,'F','owner','COMPLETED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),
                       ('OTHER','P','def',1,'F','owner','COMPLETED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE fm_form_data AS SELECT 'T' TENANT_ID,'F' FORM_DATA_ID,'form' FORM_ID,'owner' OWNER_ACCOUNT");
        jdbc.execute("CREATE TABLE fm_process_def AS SELECT 'T' TENANT_ID,'def' PROCESS_DEF_ID,'QA' PROCESS_NAME");
        jdbc.execute("CREATE TABLE fm_form_def AS SELECT 'T' TENANT_ID,'form' FORM_ID,'QA' FORM_NAME");
        jdbc.execute("""
                CREATE TABLE fm_task_action AS SELECT 'oid' OID,'T' TENANT_ID,'P' PROCESS_INSTANCE_ID,
                    'task' TASK_ID,'review' TASK_DEF_KEY,'signer' ACTOR_ACCOUNT,'APPROVE' ACTION_TYPE,
                    'APPROVED' OUTCOME,CURRENT_TIMESTAMP ACTION_DATE
                """);
        jdbc.execute("""
                CREATE TABLE fm_task_form_rule AS SELECT 'T' TENANT_ID,'def' PROCESS_DEF_ID,
                    1 PROCESS_VERSION_NO,'review' TASK_DEF_KEY,'{}' FIELD_POLICY
                """);
    }

    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }
}
