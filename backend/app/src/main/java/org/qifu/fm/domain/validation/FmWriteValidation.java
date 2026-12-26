package org.qifu.fm.domain.validation;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;
import java.util.Map;
import java.util.Set;

import org.qifu.fm.domain.ai.FmAiAccessLedger;
import org.qifu.fm.domain.ai.FmAiProviderCatalog;
import org.qifu.fm.domain.datasource.FmDataSourceDriverCatalog;
import org.qifu.fm.domain.externalapi.FmExternalApiPolicy;
import org.qifu.fm.domain.workflow.FmAssignmentRuleConfigValidator;
import org.qifu.fm.entity.FmAiAnalysis;
import org.qifu.fm.entity.FmAiAnalysisAccess;
import org.qifu.fm.entity.FmAiProvider;
import org.qifu.fm.entity.FmApiAccessLog;
import org.qifu.fm.entity.FmApiClient;
import org.qifu.fm.entity.FmApiClientKey;
import org.qifu.fm.entity.FmApiRequest;
import org.qifu.fm.entity.FmApprovalAuthority;
import org.qifu.fm.entity.FmApprovalAuthorityRule;
import org.qifu.fm.entity.FmApprovalGroup;
import org.qifu.fm.entity.FmApprovalGroupMember;
import org.qifu.fm.entity.FmAttachmentUploadFile;
import org.qifu.fm.entity.FmAttachmentUploadSession;
import org.qifu.fm.entity.FmDataActionStep;
import org.qifu.fm.entity.FmDataSourcePool;
import org.qifu.fm.entity.FmDocumentNumberRule;
import org.qifu.fm.entity.FmDocumentSequence;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeDuty;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmNotification;
import org.qifu.fm.entity.FmOrgApprovalLevel;
import org.qifu.fm.entity.FmOrgDuty;
import org.qifu.fm.entity.FmOrgLevelScheme;
import org.qifu.fm.entity.FmOrgTitle;
import org.qifu.fm.entity.FmOrgUnit;
import org.qifu.fm.entity.FmOrgUnitHead;
import org.qifu.fm.entity.FmOrgUnitVersion;
import org.qifu.fm.entity.FmProcessCategory;
import org.qifu.fm.entity.FmProcessDef;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmProcessStartPolicy;
import org.qifu.fm.entity.FmProcessStartProxy;
import org.qifu.fm.entity.FmProcessSystemTask;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.entity.FmSystemTaskAttempt;
import org.qifu.fm.entity.FmSystemTaskExecution;
import org.qifu.fm.entity.FmSystemTaskIncidentAction;
import org.qifu.fm.entity.FmTaskAction;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskAssignmentSnapshot;
import org.qifu.fm.entity.FmTaskAssignmentSnapshotDtl;
import org.qifu.fm.entity.FmTaskParallelAddSign;
import org.qifu.fm.entity.FmTaskParallelAddSignMember;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenant;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.entity.FmWorkflowDelegation;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

final class FmWriteValidation {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> YES_NO = Set.of("Y", "N");
    private static final Set<String> ACTIVE = Set.of("ACTIVE", "INACTIVE");
    private static final Set<String> INCIDENT = Set.of("OPEN", "RESOLVED", "IGNORED");
    private static final Set<String> MASTER = Set.of("DRAFT", "PUBLISHED", "INACTIVE");
    private static final Set<String> VERSION = Set.of("DRAFT", "PUBLISHED", "RETIRED");
    private static final Set<String> PROCESS = Set.of("RUNNING", "COMPLETED", "REJECTED",
            "CANCELLED", "TERMINATED", "SUSPENDED");
    private static final Set<String> ATTEMPT = Set.of("RUNNING", "SUCCEEDED", "FAILED", "ABANDONED", "CANCELLED");
    private static final Set<String> EXECUTION = Set.of("READY", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED");
    private static final Set<String> MEMBER = Set.of("PENDING", "AGREED", "DISAGREED", "REASSIGNED", "CANCELLED");

    private FmWriteValidation() {}

    @FunctionalInterface
    interface ConnectionSource {
        Connection get() throws SQLException;
    }

    // Other map commands set fixed status literals or increment counters atomically in SQL.
    static void validateCommand(String id, Map<?, ?> params) {
        switch (id) {
            case "FmProcessInstanceMapper.updateStatus" -> requiredCode(params, "targetStatus", PROCESS);
            case "FmSystemTaskAttemptMapper.finish" -> requiredCode(params, "status", ATTEMPT);
            case "FmSystemTaskExecutionMapper.finishReady" -> requiredCode(params, "status", EXECUTION);
            case "FmTaskParallelAddSignMemberMapper.completePending" ->
                    requiredCode(params, "status", Set.of("AGREED", "DISAGREED"));
            default -> { }
        }
    }

    private static void requiredCode(Map<?, ?> params, String key, Set<String> codes) {
        require(params.get(key) instanceof String value && codes.contains(value), key);
    }

    // Null properties in selective writes mean "omit". DB defaults and NOT NULL still apply.
    static void validate(Object entity, boolean insert, ConnectionSource connection) throws SQLException {
        switch (entity) {
            case FmAiAnalysis v -> {
                if (insert) require(v.getGenerationNo() != null, "GENERATION_NO");
                range("GENERATION_NO", v.getGenerationNo(), 1, Long.MAX_VALUE);
                code("FORCE_REFRESH_FLAG", v.getForceRefreshFlag(), YES_NO);
                if (insert) require(v.getExecutionStatus() != null, "EXECUTION_STATUS");
                code("EXECUTION_STATUS", v.getExecutionStatus(), Set.of("PENDING", "RUNNING", "SUCCEEDED", "FAILED"));
            }
            case FmAiAnalysisAccess v -> {
                if (insert) require(v.getResultStatus() != null, "RESULT_STATUS");
                code("RESULT_STATUS", v.getResultStatus(), Set.of("SUCCESS", "FAILURE"));
                if (insert) require(v.getAccessType() != null, "ACCESS_TYPE");
                code("ACCESS_TYPE", v.getAccessType(), FmAiAccessLedger.ACCESS_TYPES);
            }
            case FmAiProvider v -> {
                code("DEFAULT_FLAG", v.getDefaultFlag(), YES_NO);
                range("MAX_OUTPUT_TOKENS", v.getMaxOutputTokens(), 256, 32000);
                code("STATUS", v.getStatus(), ACTIVE);
                require(v.getTemperature() == null || v.getTemperature().signum() >= 0
                        && v.getTemperature().compareTo(BigDecimal.valueOf(2)) <= 0, "TEMPERATURE");
                range("TIMEOUT_SECONDS", v.getTimeoutSeconds(), 10, 120);
                if (insert) require(v.getProviderType() != null, "PROVIDER_TYPE");
                code("PROVIDER_TYPE", v.getProviderType(), FmAiProviderCatalog.providerTypes());
            }
            case FmApiAccessLog v -> {
                if (insert) require(v.getElapsedMillis() != null, "ELAPSED_MILLIS");
                range("ELAPSED_MILLIS", v.getElapsedMillis(), 0, Long.MAX_VALUE);
                if (insert) require(v.getHttpStatus() != null, "HTTP_STATUS");
                range("HTTP_STATUS", v.getHttpStatus(), 100, 599);
            }
            case FmApiClient v -> {
                if (insert) require(v.getAllowedInitiatorAccounts() != null, "ALLOWED_INITIATOR_ACCOUNTS");
                json("ALLOWED_INITIATOR_ACCOUNTS", v.getAllowedInitiatorAccounts());
                if (insert) require(v.getIpAllowlist() != null, "IP_ALLOWLIST");
                json("IP_ALLOWLIST", v.getIpAllowlist());
                if (insert) require(v.getAllowedProcessIds() != null, "ALLOWED_PROCESS_IDS");
                json("ALLOWED_PROCESS_IDS", v.getAllowedProcessIds());
                range("DAILY_QUOTA", v.getDailyQuota(), 1, Long.MAX_VALUE);
                range("RATE_LIMIT_PER_MINUTE", v.getRateLimitPerMinute(), 1, 100000);
                if (insert) require(v.getAllowedScopes() != null, "ALLOWED_SCOPES");
                json("ALLOWED_SCOPES", v.getAllowedScopes());
                code("STATUS", v.getStatus(), ACTIVE);
                if (insert) require(v.getSystemType() != null, "SYSTEM_TYPE");
                code("SYSTEM_TYPE", v.getSystemType(), FmExternalApiPolicy.SYSTEM_TYPES);
            }
            case FmApiClientKey v -> {
                range("FAILED_COUNT", v.getFailedCount(), 0, Long.MAX_VALUE);
                code("STATUS", v.getStatus(), Set.of("ACTIVE", "REVOKED", "EXPIRED"));
            }
            case FmApiRequest v -> {
                range("FORM_VERSION_NO", v.getFormVersionNo(), 1, Long.MAX_VALUE);
                range("PROCESS_VERSION_NO", v.getProcessVersionNo(), 1, Long.MAX_VALUE);
                code("REQUEST_STATUS", v.getRequestStatus(), Set.of("PROCESSING", "SUCCEEDED", "FAILED"));
            }
            case FmApprovalAuthority v -> {
                period("fm_approval_authority", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        true, insert, connection);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmApprovalAuthorityRule v -> {
                code("STATUS", v.getStatus(), ACTIVE);
                code("STOP_AFTER_APPROVAL", v.getStopAfterApproval(), YES_NO);
                if (insert) require(v.getTargetType() != null, "TARGET_TYPE");
                code("TARGET_TYPE", v.getTargetType(), FmCodes.AUTHORITY_TARGETS);
            }
            case FmApprovalGroup v -> {
                code("ASSIGNMENT_MODE", v.getAssignmentMode(), FmCodes.GROUP_MODES);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmApprovalGroupMember v -> {
                period("fm_approval_group_member", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmAttachmentUploadFile v -> {
                if (insert) require(v.getFileSize() != null, "FILE_SIZE");
                range("FILE_SIZE", v.getFileSize(), 1, Long.MAX_VALUE);
                code("FILE_STATUS", v.getFileStatus(), Set.of("TEMPORARY", "BOUND", "DELETED"));
                code("SCAN_STATUS", v.getScanStatus(), Set.of("PENDING", "CLEAN", "INFECTED", "FAILED"));
            }
            case FmAttachmentUploadSession v -> {
                code("SESSION_STATUS", v.getSessionStatus(), Set.of("OPEN", "BOUND", "EXPIRED", "CANCELLED"));
            }
            case FmDataActionStep v -> {
                range("RETRY_COUNT", v.getRetryCount(), 0, 5);
                range("RETRY_DELAY_MILLIS", v.getRetryDelayMillis(), 0, 5000);
            }
            case FmDataSourcePool v -> {
                if (insert) require(v.getDbType() != null, "DB_TYPE");
                code("DB_TYPE", v.getDbType(), FmDataSourceDriverCatalog.databaseTypes());
                range("MAXIMUM_POOL_SIZE", v.getMaximumPoolSize(), 1, 100);
                range("MINIMUM_IDLE", v.getMinimumIdle(), 0,
                        v.getMaximumPoolSize() == null ? 10 : v.getMaximumPoolSize());
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmDocumentNumberRule v -> {
                if (insert) require(v.getSequenceLength() != null, "SEQUENCE_LENGTH");
                range("SEQUENCE_LENGTH", v.getSequenceLength(), 4, 12);
                if (insert) require(v.getPeriodType() != null, "PERIOD_TYPE");
                code("PERIOD_TYPE", v.getPeriodType(), Set.of("NONE", "YEAR", "MONTH"));
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmDocumentSequence v -> {
                range("CURRENT_NO", v.getCurrentNo(), 0, Long.MAX_VALUE);
                range("LOCK_VERSION", v.getLockVersion(), 0, Long.MAX_VALUE);
            }
            case FmEmployee v -> {
                period("fm_employee", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmEmployeeDuty v -> {
                period("fm_employee_duty", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("IS_PRIMARY", v.getIsPrimary(), YES_NO);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmEmployeeOrgAssignment v -> {
                period("fm_employee_org_assignment", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("MANAGER_SOURCE", v.getManagerSource(), FmCodes.MANAGER_SOURCES);
                require("EXPLICIT".equals(v.getManagerSource()) == (v.getDirectManagerAssignmentId() != null),
                        "DIRECT_MANAGER_ASSIGNMENT_ID");
                code("IS_PRIMARY", v.getIsPrimary(), YES_NO);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmFormData v -> {
                range("REVISION_NO", v.getRevisionNo(), 1, Long.MAX_VALUE);
                range("LOCK_VERSION", v.getLockVersion(), 0, Long.MAX_VALUE);
                code("DATA_STATUS", v.getDataStatus(), Set.of(
                        "DRAFT", "SUBMITTED", "RETURNED",
                        "COMPLETED", "REJECTED", "CANCELLED"));
            }
            case FmFormDef v -> {
                code("STATUS", v.getStatus(), MASTER);
            }
            case FmFormVersion v -> {
                code("VERSION_STATUS", v.getVersionStatus(), VERSION);
            }
            case FmNotification v -> {
                code("CHANNEL_TYPE", v.getChannelType(), Set.of("IN_APP", "EMAIL"));
                range("RETRY_COUNT", v.getRetryCount(), 0, Long.MAX_VALUE);
                code("DELIVERY_STATUS", v.getDeliveryStatus(), Set.of("PENDING", "SENT", "FAILED", "READ"));
            }
            case FmOrgApprovalLevel v -> {
                period("fm_org_approval_level", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("IS_HIGHEST_LEVEL", v.getIsHighestLevel(), YES_NO);
                if (insert) require(v.getLevelOrder() != null, "LEVEL_ORDER");
                range("LEVEL_ORDER", v.getLevelOrder(), 0, Long.MAX_VALUE);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmOrgDuty v -> {
                period("fm_org_duty", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("STATUS", v.getStatus(), ACTIVE);
                code("DUTY_TYPE", v.getDutyType(), FmCodes.DUTY_TYPES);
            }
            case FmOrgLevelScheme v -> {
                period("fm_org_level_scheme", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("IS_DEFAULT", v.getIsDefault(), YES_NO);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmOrgTitle v -> {
                period("fm_org_title", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("IS_MANAGER_TITLE", v.getIsManagerTitle(), YES_NO);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmOrgUnit v -> {
                range("CURRENT_VERSION_NO", v.getCurrentVersionNo(), 1, Long.MAX_VALUE);
            }
            case FmOrgUnitHead v -> {
                period("fm_org_unit_head", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("STATUS", v.getStatus(), ACTIVE);
                if (insert) require(v.getHeadType() != null, "HEAD_TYPE");
                code("HEAD_TYPE", v.getHeadType(), FmCodes.HEAD_TYPES);
            }
            case FmOrgUnitVersion v -> {
                period("fm_org_unit_version", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        true, insert, connection);
                if (insert) require(v.getTreeDepth() != null, "TREE_DEPTH");
                range("TREE_DEPTH", v.getTreeDepth(), 0, Long.MAX_VALUE);
                code("STATUS", v.getStatus(), ACTIVE);
                if (insert) require(v.getVersionNo() != null, "VERSION_NO");
                range("VERSION_NO", v.getVersionNo(), 1, Long.MAX_VALUE);
                code("IS_VIRTUAL", v.getIsVirtual(), YES_NO);
            }
            case FmProcessCategory v -> {
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmProcessDef v -> {
                code("STATUS", v.getStatus(), MASTER);
            }
            case FmProcessInstance v -> {
                code("INSTANCE_STATUS", v.getInstanceStatus(), PROCESS);
            }
            case FmProcessStartPolicy v -> {
                code("ALLOW_START", v.getAllowStart(), YES_NO);
                if (insert) require(v.getSubjectType() != null, "SUBJECT_TYPE");
                code("SUBJECT_TYPE", v.getSubjectType(), FmCodes.START_SUBJECTS);
            }
            case FmProcessStartProxy v -> {
                if (insert) require(v.getPrincipalAccount() != null, "PRINCIPAL_ACCOUNT");
                different("PROXY_ACCOUNT", v.getPrincipalAccount(), v.getProxyAccount());
                if (insert) require(v.getEffectiveTo() != null, "EFFECTIVE_TO");
                period("fm_process_start_proxy", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        true, insert, connection);
                code("SCOPE_TYPE", v.getScopeType(), Set.of("ALL", "PROCESS"));
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmProcessSystemTask v -> {
                if (insert) require(v.getTimeoutMs() != null, "TIMEOUT_MS");
                range("TIMEOUT_MS", v.getTimeoutMs(), 100, 10000);
                if (insert) require(v.getTaskType() != null, "TASK_TYPE");
                code("TASK_TYPE", v.getTaskType(), Set.of("GROOVY"));
            }
            case FmProcessVersion v -> {
                code("VERSION_STATUS", v.getVersionStatus(), VERSION);
            }
            case FmSystemTaskAttempt v -> {
                if (insert) require(v.getGeneration() != null, "GENERATION");
                range("GENERATION", v.getGeneration(), 1, Long.MAX_VALUE);
                range("ATTEMPT_NO", v.getAttemptNo(), 1, Long.MAX_VALUE);
                code("STATUS", v.getStatus(), ATTEMPT);
            }
            case FmSystemTaskExecution v -> {
                range("GENERATION", v.getGeneration(), 0, Long.MAX_VALUE);
                range("ATTEMPT_NO", v.getAttemptNo(), 0, Long.MAX_VALUE);
                if (v.getInvocationId() != null) {
                    String original = v.getParentInvocationId();
                    if (!insert) {
                        try (var query = lock(connection, "fm_system_task_execution", "PARENT_INVOCATION_ID", v.getOid());
                                var row = query.executeQuery()) {
                            if (row.next()) original = row.getString(1);
                        }
                    }
                    different("INVOCATION_ID", original, v.getInvocationId());
                }
                code("STATUS", v.getStatus(), EXECUTION);
                if (insert) require(v.getTaskType() != null, "TASK_TYPE");
                code("TASK_TYPE", v.getTaskType(), Set.of("GROOVY", "DATA_ACTION"));
            }
            case FmSystemTaskIncidentAction v -> {
                incident(v);
                if (insert) require(v.getFromStatus() != null, "FROM_STATUS");
                code("FROM_STATUS", v.getFromStatus(), INCIDENT);
                if (insert) require(v.getActionNo() != null, "ACTION_NO");
                range("ACTION_NO", v.getActionNo(), 1, Long.MAX_VALUE);
                if (insert) require(v.getToStatus() != null, "TO_STATUS");
                code("TO_STATUS", v.getToStatus(), INCIDENT);
            }
            case FmTaskAction v -> {
                if (insert) require(v.getActionType() != null, "ACTION_TYPE");
                if (insert || v.getActionType() != null) FmTaskActionType.require(v.getActionType());
            }
            case FmTaskAssignmentRule v -> {
                range("MAX_RESULTS", v.getMaxResults(), 1, 1000);
                if (insert) require(v.getResolverType() != null, "RESOLVER_TYPE");
                code("RESOLVER_TYPE", v.getResolverType(), FmAssignmentRuleConfigValidator.RESOLVER_TYPES);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmTaskAssignmentSnapshot v -> {
                if (insert) require(v.getResolutionStatus() != null, "RESOLUTION_STATUS");
                code("RESOLUTION_STATUS", v.getResolutionStatus(), Set.of("RESOLVED", "INCIDENT", "SUPERSEDED"));
            }
            case FmTaskAssignmentSnapshotDtl v -> {
                if (insert) require(v.getResultType() != null, "RESULT_TYPE");
                code("RESULT_TYPE", v.getResultType(), Set.of("ASSIGNEE", "CANDIDATE", "DELEGATE"));
            }
            case FmTaskParallelAddSign v -> {
                if (insert) require(v.getTotalCount() != null, "TOTAL_COUNT");
                counters(v, insert, connection);
                if (insert) require(v.getStatus() != null, "STATUS");
                code("STATUS", v.getStatus(), Set.of("WAITING", "COMPLETED", "CANCELLED"));
            }
            case FmTaskParallelAddSignMember v -> {
                if (insert) require(v.getStatus() != null, "STATUS");
                code("STATUS", v.getStatus(), MEMBER);
            }
            case FmTaskPolicy v -> {
                code("COMMENT_REQUIRED", v.getCommentRequired(), FmCodes.COMMENTS);
                range("DUE_HOURS", v.getDueHours(), 1, 8760);
                code("DUPLICATE_POLICY", v.getDuplicatePolicy(), FmCodes.DUPLICATES);
                code("ASSIGNMENT_MODE", v.getAssignmentMode(), FmCodes.TASK_MODES);
                range("PARALLEL_ADD_SIGN_MAX_MEMBERS", v.getParallelAddSignMaxMembers(), 1, 20);
                code("ALLOW_PARALLEL_ADD_SIGN", v.getAllowParallelAddSign(), YES_NO);
                code("PARALLEL_ADD_SIGN_COMMENT_REQUIRED", v.getParallelAddSignCommentRequired(), YES_NO);
                reminder(v, insert, connection);
                code("SELF_APPROVAL_POLICY", v.getSelfApprovalPolicy(), FmCodes.SELF_APPROVAL);
                code("ALLOW_REJECT", v.getAllowReject(), YES_NO);
                code("ALLOW_RETURN", v.getAllowReturn(), YES_NO);
                code("ALLOW_TRANSFER", v.getAllowTransfer(), YES_NO);
                code("ALLOW_ADD_SIGN", v.getAllowAddSign(), YES_NO);
            }
            case FmTenant v -> {
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmTenantAccount v -> {
                period("fm_tenant_account", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        false, insert, connection);
                code("IS_DEFAULT", v.getIsDefault(), YES_NO);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            case FmWorkflowDelegation v -> {
                if (insert) require(v.getPrincipalAccount() != null, "PRINCIPAL_ACCOUNT");
                if (v.getDelegateAccount() != null) {
                    String original = v.getPrincipalAccount();
                    if (!insert) {
                        try (var query = lock(connection, "fm_workflow_delegation", "PRINCIPAL_ACCOUNT", v.getOid());
                                var row = query.executeQuery()) {
                            if (row.next()) original = row.getString(1);
                        }
                    }
                    different("DELEGATE_ACCOUNT", original, v.getDelegateAccount());
                }
                if (insert) require(v.getEffectiveTo() != null, "EFFECTIVE_TO");
                period("fm_workflow_delegation", v.getOid(), v.getEffectiveFrom(), v.getEffectiveTo(),
                        true, insert, connection);
                code("ALLOW_REDELEGATE", v.getAllowRedelegate(), YES_NO);
                code("PROHIBIT_SELF_APPROVAL", v.getProhibitSelfApproval(), YES_NO);
                code("SCOPE_TYPE", v.getScopeType(), FmCodes.DELEGATION_SCOPES);
                code("STATUS", v.getStatus(), ACTIVE);
            }
            default -> { }
        }
    }

    private static void require(boolean valid, String field) {
        if (!valid) {
            throw new IllegalArgumentException("資料驗證失敗：" + field);
        }
    }

    private static void code(String field, String value, Set<String> allowed) {
        require(value == null || allowed.contains(value), field);
    }

    private static void range(String field, Number value, long min, long max) {
        if (value != null) {
            require(value.longValue() >= min && value.longValue() <= max, field);
        }
    }

    private static void json(String field, String value) {
        if (value == null) {
            return;
        }
        try {
            require(!JSON.readTree(value).isMissingNode(), field);
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalArgumentException("JSON 格式錯誤：" + field);
        }
    }

    private static void different(String field, String first, String second) {
        if (first != null && second != null) {
            require(!first.stripTrailing().equalsIgnoreCase(second.stripTrailing()), field);
        }
    }

    private static void period(String table, String oid, Date from, Date to, boolean selectiveEnd,
            boolean insert, ConnectionSource connection) throws SQLException {
        if (!insert && (from == null && to != null || selectiveEnd && to == null && from != null)) {
            try (var query = lock(connection, table, "EFFECTIVE_FROM, EFFECTIVE_TO", oid);
                    var row = query.executeQuery()) {
                if (!row.next()) {
                    return;
                }
                if (from == null) {
                    from = row.getTimestamp(1);
                }
                if (to == null) {
                    to = row.getTimestamp(2);
                }
            }
        }
        require(to == null || from == null || to.getTime() > from.getTime(), "EFFECTIVE_TO");
    }

    // Only compile-time table and column names are passed here. Lock on the mapper's
    // own connection so another transaction cannot change a paired field mid-update.
    private static java.sql.PreparedStatement lock(ConnectionSource source, String table,
            String columns, String oid) throws SQLException {
        Connection db = source.get();
        if (db.getAutoCommit()) {
            throw new IllegalStateException("部分欄位更新必須在交易內執行");
        }
        var query = db.prepareStatement("SELECT " + columns + " FROM " + table + " WHERE OID = ? FOR UPDATE");
        query.setString(1, oid);
        return query;
    }

    private static void reminder(FmTaskPolicy policy, boolean insert, ConnectionSource connection)
            throws SQLException {
        Integer due = policy.getDueHours();
        Integer reminder = policy.getReminderBeforeHours();
        if (!insert && (due == null) != (reminder == null)) {
            try (var query = lock(connection, "fm_task_policy", "DUE_HOURS, REMINDER_BEFORE_HOURS",
                    policy.getOid()); var row = query.executeQuery()) {
                if (!row.next()) {
                    return;
                }
                if (due == null) {
                    due = row.getObject(1, Integer.class);
                }
                if (reminder == null) {
                    reminder = row.getObject(2, Integer.class);
                }
            }
        }
        require(reminder == null || due != null && reminder >= 0 && reminder < due, "REMINDER_BEFORE_HOURS");
    }

    private static void counters(FmTaskParallelAddSign batch, boolean insert, ConnectionSource connection)
            throws SQLException {
        Integer total = batch.getTotalCount();
        Integer completed = batch.getCompletedCount();
        Integer agree = batch.getAgreeCount();
        Integer disagree = batch.getDisagreeCount();
        if (!insert) {
            if (completed == null && agree == null && disagree == null) {
                return;
            }
            try (var query = lock(connection, "fm_task_parallel_add_sign",
                    "TOTAL_COUNT, COMPLETED_COUNT, AGREE_COUNT, DISAGREE_COUNT", batch.getOid());
                    var row = query.executeQuery()) {
                if (!row.next()) {
                    return;
                }
                total = row.getInt(1);
                completed = completed == null ? row.getInt(2) : completed;
                agree = agree == null ? row.getInt(3) : agree;
                disagree = disagree == null ? row.getInt(4) : disagree;
            }
        }
        int done = completed == null ? 0 : completed;
        int yes = agree == null ? 0 : agree;
        int no = disagree == null ? 0 : disagree;
        require(total != null && total >= 1 && total <= 20 && done >= 0 && done <= total
                && yes >= 0 && no >= 0 && (long) yes + no == done, "TOTAL_COUNT / COMPLETED_COUNT");
    }

    private static void incident(FmSystemTaskIncidentAction action) {
        String from = action.getFromStatus();
        String to = action.getToStatus();
        Integer generation = action.getExpectedGeneration();
        boolean target = action.getTargetInvocationId() != null;
        boolean hash = action.getRequestSha256() != null;
        boolean ready = "OPEN".equals(from) && generation != null && generation > 0;
        require(from != null && to != null && action.getActionType() != null, "INCIDENT_ACTION");
        require(switch (action.getActionType()) {
            case "STATUS" -> !from.equals(to) && generation == null && !target && !hash;
            case "RETRY" -> ready && "OPEN".equals(to) && !target && !hash;
            case "RECALCULATE" -> ready && "IGNORED".equals(to) && target && hash;
            default -> false;
        }, "INCIDENT_ACTION");
    }
}
