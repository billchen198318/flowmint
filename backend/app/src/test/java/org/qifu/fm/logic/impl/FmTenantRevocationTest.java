package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.attachment.FmAttachmentDownloadService;
import org.qifu.fm.domain.attachment.FmAttachmentStorageService;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.dto.command.FmProcessStartLoadCommand;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTenant;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.mapper.FmTenantAccountMapper;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTenantService;
import org.qifu.fm.service.impl.FmTenantAccountServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import tools.jackson.databind.ObjectMapper;

class FmTenantRevocationTest {
    @ParameterizedTest
    @ValueSource(strings = {"DELETE", "INACTIVE", "EXPIRED"})
    void sameLoginLosesAccessBeforeReadingAnySubmission(String mode) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class)) {
            var user = mock(User.class);
            when(user.getUsername()).thenReturn("user");
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("""
                    CREATE TABLE fm_tenant_account (TENANT_ID VARCHAR, ACCOUNT VARCHAR, STATUS VARCHAR,
                        EFFECTIVE_FROM TIMESTAMP, EFFECTIVE_TO TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO fm_tenant_account VALUES ('T','user','ACTIVE',NULL,NULL),
                        ('T','other','ACTIVE',NULL,NULL),('B','user','ACTIVE',NULL,NULL)
                    """);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmTenantAccountMapper.xml"));
            var accounts = new FmTenantAccountServiceImpl(
                    new SqlSessionTemplate(factory.getObject()).getMapper(FmTenantAccountMapper.class));
            var tenants = mock(IFmTenantService.class);
            var active = List.of(tenant("T"), tenant("B"));
            when(tenants.selectListByParams(anyMap())).thenReturn(result(active));
            when(tenants.selectListByParams(Map.of("status", "ACTIVE"), "TENANT_NAME", "ASC"))
                    .thenReturn(result(active));
            var guard = new FmTenantAccessGuard(accounts, tenants);
            var forms = mock(IFmFormDataService.class);
            var processes = mock(IFmProcessInstanceService.class);
            var audit = mock(IFmRuntimeAuditLogicService.class);
            var form = new FmFormData();
            form.setFormId("form");
            form.setFormVersionNo(1);
            form.setFormDataId("data");
            form.setBusinessKey("business");
            form.setOwnerAccount("user");
            var process = new FmProcessInstance();
            process.setFormDataId("data");
            process.setProcessDefId("process");
            process.setProcessVersionNo(1);
            process.setProcessInstanceId("instance");
            process.setInitiatorAccount("user");
            when(forms.selectListByParams(Map.of("tenantId", "T", "idempotencyKey", "old")))
                    .thenReturn(result(List.of(form)));
            when(forms.selectListByParams(Map.of("tenantId", "T", "idempotencyKey", "new")))
                    .thenReturn(result(List.of()));
            when(processes.selectListByParams(anyMap())).thenReturn(result(List.of(process)));
            when(audit.originalSubmissionContent("T", "instance", "data")).thenReturn("{}");
            var runtime = new FmProcessRuntimeLogicServiceImpl(
                    null, null, null, null, null, null, null, null, forms, processes,
                    null, null, null, null, null, null, null, accounts, tenants, null,
                    audit, null, new ObjectMapper(), null, null);
            var storage = mock(FmAttachmentStorageService.class);
            var downloads = new FmAttachmentDownloadService(new NamedParameterJdbcTemplate(jdbc),
                    guard, storage, null, new ObjectMapper(), null, null, null);
            jdbc.execute("CREATE TABLE fm_form_data AS SELECT 'T' TENANT_ID, 'data' FORM_DATA_ID, 'user' OWNER_ACCOUNT");
            jdbc.execute("""
                    CREATE TABLE fm_process_instance (TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR, INITIATOR_ACCOUNT VARCHAR,
                        PROCESS_INSTANCE_ID VARCHAR, PROCESS_DEF_ID VARCHAR, PROCESS_VERSION_NO INT)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_attachment AS SELECT 'T' TENANT_ID, 'data' FORM_DATA_ID, 'proof' FIELD_KEY,
                        'file' ATTACHMENT_ID, 'oid' FILE_OID, 'a.txt' FILE_NAME, 'text/plain' CONTENT_TYPE,
                        1 FILE_SIZE, '684888c0ebb17f374298b65ee2807526c066094c701bcc7ebbe1c1095f494fc1' CONTENT_SHA256,
                        TIMESTAMP '2026-01-01 00:00:00' CDATE, 'ACTIVE' STATUS
                    """);
            Date date = jdbc.queryForObject("SELECT CDATE FROM fm_attachment", java.sql.Timestamp.class);
            when(storage.readFormal("T", "oid", date)).thenReturn(new byte[]{42});
            assertEquals(2, runtime.tenants().getValue().size());
            assertArrayEquals(new byte[]{42}, downloads.download("T", "file").content());
            assertEquals("instance", runtime.submit(command("old")).getValue().processInstanceId());
            clearInvocations(forms, processes, audit, storage);

            String change = switch (mode) {
                case "DELETE" -> "DELETE FROM fm_tenant_account";
                case "INACTIVE" -> "UPDATE fm_tenant_account SET STATUS='INACTIVE'";
                default -> "UPDATE fm_tenant_account SET EFFECTIVE_TO=TIMESTAMP '2000-01-01 00:00:00'";
            };
            assertEquals(1, jdbc.update(change + " WHERE ACCOUNT='user' AND TENANT_ID='T'"));
            assertEquals(List.of("B"), runtime.tenants().getValue().stream().map(t -> t.tenantId()).toList());
            guard.requireAccess("B");
            assertThrows(ServiceException.class, () -> runtime.loadStart(
                    new FmProcessStartLoadCommand("T", "process", "user")));
            assertThrows(ServiceException.class, () -> downloads.download("T", "file"));
            assertThrows(ServiceException.class, () -> runtime.submit(command("old")));
            assertThrows(ServiceException.class, () -> runtime.submit(command("new")));
            verifyNoInteractions(forms, processes, audit, storage);
        }
    }

    private FmProcessSubmitCommand command(String key) {
        return new FmProcessSubmitCommand("T", "process", "form", 1, key, "user", Map.of(), null, 1);
    }

    private FmTenant tenant(String id) {
        var tenant = new FmTenant();
        tenant.setTenantId(id);
        tenant.setStatus("ACTIVE");
        return tenant;
    }

    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }
}
