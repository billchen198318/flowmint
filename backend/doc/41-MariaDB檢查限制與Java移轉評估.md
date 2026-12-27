# FlowMint 的 MariaDB CHECK 盤點與 Java 移轉評估

2026-12-23，本機 flowmint，MariaDB 12.3.2。下方盤點保留移轉前的條件，範圍為表名前三字元是 fm_ 的基礎表。本機套用移轉後剩餘 0 條 CHECK。

## 本機移轉與驗證

**本機驗收完成。** 使用者已手動重新匯入 `flowmint`。重新查詢 MariaDB 的 `information_schema`，目前 60 張 `fm_*` 基礎表合計 0 條 CHECK。下方 2026-12-23 的數字保留作為移轉時的盤點基準。循序及平行加簽的驗收結果見[實測紀錄第 5、6 項](40-簽核流程實測與回歸測試紀錄.md#測試順序)。

- `org.qifu.fm.domain.validation` 的 `FmWriteInterceptor` 由 `MyBatisConfig` 註冊。寫入前由 `FmWriteValidation` 驗證實體及更新命令，代碼集見 `FmCodes`、`FmTaskActionType` 及各領域的既有定義。涉及跨欄位的部分更新會視需要鎖定並讀取原值。
- 無 CHECK 的隔離庫驗證了 137 條 MyBatis 規則的合法與非法值，另實際寫入 21 種簽核動作並回滾。其餘 3 條走 JDBC。附件由 `FmAttachmentBindingService` 拒絕負檔案大小，狀態使用固定 SQL 值，負值有單元測試。指派異常由 `FmAssignmentIncidentRecorder` 寫入固定狀態，隔離庫已驗證 OPEN、RESOLVED、IGNORED。
- 其他環境先停用舊版寫入程式並部署新版 Java，再於維護時段套用[移轉腳本](migrations/2026-12-23-new-030-java-validation.sql)。直接 SQL 可繞過 Java，應限制寫入權限。若匯入舊版安裝檔，須重新套用此腳本。
- MariaDB 逐表提交 DDL。完整移除後如需還原，先停寫並確認現有資料符合原條件，再執行[回復腳本](rollback/2026-12-23-new-030-java-validation.sql)。若移轉中斷，先核對已移除的條件。隔離庫已驗證移除、還原 140 條、再次移除及重複套用移轉腳本。

## 移轉目標與順序

依[資料庫規範](13-資料庫規範.md)及 [NEW-030](../../BUG_AUDIT_NEW.md#new-030)，最終以新建庫及升級庫的 `fm_*` 表均無 CHECK 為驗收標準。以下是原始盤點基準與移轉計畫。

| 移轉順序 | 條數 | Java 驗證重點 |
|---|---:|---|
| A 業務代碼 | 9 | 先統一簽核動作，再處理事件、通道與可擴充類型。 |
| B 流程政策 | 14 | 驗證授權、派送、取號及相依欄位，拒絕未知政策。 |
| C 狀態 | 23 | 同時驗證狀態值、允許的轉換及操作權。 |
| D 固定值 | 37 | 23 條 ACTIVE / INACTIVE、14 條 Y / N。逐欄核對空值及預設值。 |
| E 資料完整性 | 57 | 驗證數量、日期、JSON 及跨欄位條件，補上並行寫入測試。 |

共 59 張表，53 張設有 140 條 CHECK。A、B、C 是 38 張表上的 46 條業務代碼與狀態限制。未設 CHECK 的 6 張表為 `fm_data_action`、`fm_data_action_execution_audit`、`fm_data_action_version`、`fm_form_snapshot`、`fm_process_groovy_manifest`、`fm_task_form_rule`。未找到 ENUM 或 SET 欄位。主鍵、外鍵、唯一鍵及 NOT NULL 不計入。

## 第一個案例：fm_task_action.ACTION_TYPE

1. 建立 FmTaskActionType，涵蓋本機現有 21 個代碼，包括歷史相容用的 COMMENT。保留 VARCHAR(30) NOT NULL，使用穩定字串。一般簽核 API 仍只允許自己的動作子集，不能開放呼叫者提交任意稽核動作。
2. [FmRuntimeAuditLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmRuntimeAuditLogicServiceImpl.java#L137) 起單寫入固定值，一般與平行加簽在第 189、241 行寫入傳入的字串。三條路徑都應在保存快照及歷程之前驗證。[FmGroovyRuntimeCommitLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmGroovyRuntimeCommitLogicServiceImpl.java#L142) 另寫 SYSTEM_TASK_APPLY 到表單快照，兩張表不宜直接共用完全相同的合法值集合。
3. 測試未知值、空值、過長、未授權、舊資料讀取、失敗回滾及各加簽動作。核對 MyBatis、批次、匯入與其他服務的寫入路徑，限制繞過 Java 的直接寫入。
4. 先部署 Java 驗證，再以獨立 migration 移除 CK_FM_TASK_ACTION_TYPE，並同步更新新安裝定義。驗證新舊版本的讀取相容性及回復方案。
5. 目前 fm_task_action 與 fm_process_instance 均為 0 筆，沒有歷史資料可驗證。下表為對照原始碼的檢視起點，包含驗證器、寫入端及使用端，未逐一執行寫入測試。

## A、B 組的 Java 對照

| 組別 | 欄位 | Java 位置 | 注意事項 |
|---|---|---|---|
| A | `fm_ai_analysis_access.ACCESS_TYPE` | [FmAiAccessLedger](../app/src/main/java/org/qifu/fm/domain/ai/FmAiAccessLedger.java#L19) | 集中事件代碼，結果狀態另行驗證。 |
| A | `fm_ai_provider.PROVIDER_TYPE` | [FmAiProviderCatalog](../app/src/main/java/org/qifu/fm/domain/ai/FmAiProviderCatalog.java#L16) | 由供應商目錄驗證，保留端點與主機限制。 |
| A | `fm_api_client.SYSTEM_TYPE` | [FmExternalApiPolicy](../app/src/main/java/org/qifu/fm/domain/externalapi/FmExternalApiPolicy.java#L24) | 已有標準化後的類型檢查，批次匯入也要共用。 |
| A | `fm_data_source_pool.DB_TYPE` | [FmDataSourceDriverCatalog](../app/src/main/java/org/qifu/fm/domain/datasource/FmDataSourceDriverCatalog.java#L10) | 以註冊的驅動目錄驗證，另核對連線字串與驅動配對。 |
| A | `fm_notification.CHANNEL_TYPE` | [FmNotificationPublisher](../app/src/main/java/org/qifu/fm/domain/notification/FmNotificationPublisher.java#L61) | 整合站內與郵件通道，確認發送器支援新通道。 |
| A | `fm_org_duty.DUTY_TYPE` | [FmOrgDutyLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmOrgDutyLogicServiceImpl.java#L251) | 已有職責種類清單，需核對匯入和更新路徑。 |
| A | `fm_org_unit_head.HEAD_TYPE` | [FmOrgUnitHeadLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmOrgUnitHeadLogicServiceImpl.java#L179) | 已有主管類型清單，保留資格與期間檢查。 |
| A | `fm_task_action.ACTION_TYPE` | [FmRuntimeAuditLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmRuntimeAuditLogicServiceImpl.java#L153) | 優先統一送單、一般動作與平行加簽寫入。 |
| A | `fm_task_assignment_rule.RESOLVER_TYPE` | [FmAssignmentRuleConfigValidator](../app/src/main/java/org/qifu/fm/domain/workflow/FmAssignmentRuleConfigValidator.java#L15) | 合併重複的解析器清單，保留發布前參數與執行期驗證。 |
| B | `fm_approval_authority_rule.TARGET_TYPE` | [FmApprovalAuthorityLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmApprovalAuthorityLogicServiceImpl.java#L225) | 目標類型影響簽核人，應驗證目標及租戶。 |
| B | `fm_approval_group.ASSIGNMENT_MODE` | [FmApprovalGroupLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmApprovalGroupLogicServiceImpl.java#L235) | 群組只允許三種模式，不能直接使用任務政策的五種模式。 |
| B | `fm_document_number_rule.PERIOD_TYPE` | [FmDocumentNumberService](../app/src/main/java/org/qifu/fm/domain/runtime/FmDocumentNumberService.java#L133) | 此處是取號時的期間判斷，規則寫入及跨月重置也要測。 |
| B | `fm_employee_org_assignment.MANAGER_SOURCE` | [FmEmployeeOrgAssignmentLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmEmployeeOrgAssignmentLogicServiceImpl.java#L172) | 指定主管與主管來源互相依賴，將 CK_FM_EOA_MANAGER_REF 的跨欄位規則一併移至 Java。 |
| B | `fm_process_start_policy.SUBJECT_TYPE` | [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1066) | 發單授權主體，未知代碼須拒絕。 |
| B | `fm_process_start_proxy.SCOPE_TYPE` | [FmProcessStartProxyEvaluator](../app/src/main/java/org/qifu/fm/domain/runtime/FmProcessStartProxyEvaluator.java#L31) | 此處為使用端，還需核對代理範圍寫入與授權。 |
| B | `fm_process_system_task.TASK_TYPE` | [FmGroovyDraftValidator](../app/src/main/java/org/qifu/fm/domain/workflow/FmGroovyDraftValidator.java#L76) | 目前只綁定 GROOVY，不能由執行表推論這裡也允許 DATA_ACTION。 |
| B | `fm_system_task_execution.TASK_TYPE` | [FmGroovyRuntimeClaimLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmGroovyRuntimeClaimLogicServiceImpl.java#L153) | 執行表有兩種類型，需同步確認執行器及重試分派。 |
| B | `fm_task_assignment_snapshot_dtl.RESULT_TYPE` | [FmRuntimeAuditLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmRuntimeAuditLogicServiceImpl.java#L274) | 指派快照明細影響歷史解讀，需核對各指派來源。 |
| B | `fm_task_policy.COMMENT_REQUIRED` | [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1265) | 發布與執行端都要檢查意見必填時機。 |
| B | `fm_task_policy.DUPLICATE_POLICY` | [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1263) | 關係補件後的簽核輪次，需回歸 NEW-028。 |
| B | `fm_task_policy.ASSIGNMENT_MODE` | [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1258) | 會簽、循序及補件的派送必須與 BPMN 一致。 |
| B | `fm_task_policy.SELF_APPROVAL_POLICY` | [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1261) | 未知自簽規則不得降級為允許。 |
| B | `fm_workflow_delegation.SCOPE_TYPE` | [FmWorkflowDelegationLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmWorkflowDelegationLogicServiceImpl.java#L184) | 代理範圍需同步檢查對象、期間與撤銷。 |

通知郵件另見 [FmNotificationMailOutbox](../app/src/main/java/org/qifu/fm/domain/notification/FmNotificationMailOutbox.java#L105)。解析器清單另見 [FmProcessDefLogicServiceImpl](../app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1204)，宜先整合 Java 內的重複定義。

## 複合規則的 Java 驗證範例

- CK_FM_TPAS_COUNTS 移轉後，由 Java 在交易內鎖定批次或核對版本，驗證人數上限、已回覆數不超過總數、同意數加不同意數等於已回覆數。
- CK_FM_STIA_CHANGE 由 Java 依異常處理動作驗證狀態、世代與請求欄位組合，不能只驗證 Enum。
- JSON_VALID 由 Java 解析 JSON 並檢查結構與授權。日期起訖、禁止自己代理自己等規則也由 Java 共用驗證器處理。

## 逐條明細

| 組別 | 資料表 | CHECK 名稱 | MariaDB 原始條件 |
|---|---|---|---|
| E | `fm_ai_analysis` | `CK_FM_AI_ANALYSIS_GENERATION` | `` `GENERATION_NO` >= 1 `` |
| D | `fm_ai_analysis` | `CK_FM_AI_ANALYSIS_REFRESH` | `` `FORCE_REFRESH_FLAG` in ('Y','N') `` |
| C | `fm_ai_analysis` | `CK_FM_AI_ANALYSIS_STATUS` | `` `EXECUTION_STATUS` in ('PENDING','RUNNING','SUCCEEDED','FAILED') `` |
| C | `fm_ai_analysis_access` | `CK_FM_AI_ANALYSIS_ACCESS_STATUS` | `` `RESULT_STATUS` in ('SUCCESS','FAILURE') `` |
| A | `fm_ai_analysis_access` | `CK_FM_AI_ANALYSIS_ACCESS_TYPE` | `` `ACCESS_TYPE` in ('CLICK','START','CACHE_HIT','READ','SUCCEEDED','FAILED') `` |
| D | `fm_ai_provider` | `CK_FM_AI_PROVIDER_DEFAULT` | `` `DEFAULT_FLAG` in ('Y','N') `` |
| E | `fm_ai_provider` | `CK_FM_AI_PROVIDER_OUTPUT_TOKENS` | `` `MAX_OUTPUT_TOKENS` between 256 and 32000 `` |
| D | `fm_ai_provider` | `CK_FM_AI_PROVIDER_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_ai_provider` | `CK_FM_AI_PROVIDER_TEMPERATURE` | `` `TEMPERATURE` >= 0 and `TEMPERATURE` <= 2 `` |
| E | `fm_ai_provider` | `CK_FM_AI_PROVIDER_TIMEOUT` | `` `TIMEOUT_SECONDS` between 10 and 120 `` |
| A | `fm_ai_provider` | `CK_FM_AI_PROVIDER_TYPE` | `` `PROVIDER_TYPE` in ('OPENAI','GEMINI','GROQ','OPENROUTER') `` |
| E | `fm_api_access_log` | `CK_FM_API_ACCESS_ELAPSED` | `` `ELAPSED_MILLIS` >= 0 `` |
| E | `fm_api_access_log` | `CK_FM_API_ACCESS_HTTP` | `` `HTTP_STATUS` between 100 and 599 `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_INITIATORS` | `` json_valid(`ALLOWED_INITIATOR_ACCOUNTS`) `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_IPS` | `` json_valid(`IP_ALLOWLIST`) `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_PROCESSES` | `` json_valid(`ALLOWED_PROCESS_IDS`) `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_QUOTA` | `` `DAILY_QUOTA` >= 1 `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_RATE` | `` `RATE_LIMIT_PER_MINUTE` between 1 and 100000 `` |
| E | `fm_api_client` | `CK_FM_API_CLIENT_SCOPES` | `` json_valid(`ALLOWED_SCOPES`) `` |
| D | `fm_api_client` | `CK_FM_API_CLIENT_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| A | `fm_api_client` | `CK_FM_API_CLIENT_SYSTEM` | `` `SYSTEM_TYPE` in ('ERP','MES','HR','OTHER') `` |
| E | `fm_api_client_key` | `CK_FM_API_CLIENT_KEY_FAILED` | `` `FAILED_COUNT` >= 0 `` |
| C | `fm_api_client_key` | `CK_FM_API_CLIENT_KEY_STATUS` | `` `STATUS` in ('ACTIVE','REVOKED','EXPIRED') `` |
| E | `fm_api_request` | `CK_FM_API_REQUEST_FORM_VERSION` | `` `FORM_VERSION_NO` is null or `FORM_VERSION_NO` >= 1 `` |
| E | `fm_api_request` | `CK_FM_API_REQUEST_PROCESS_VERSION` | `` `PROCESS_VERSION_NO` is null or `PROCESS_VERSION_NO` >= 1 `` |
| C | `fm_api_request` | `CK_FM_API_REQUEST_STATUS` | `` `REQUEST_STATUS` in ('PROCESSING','SUCCEEDED','FAILED') `` |
| E | `fm_approval_authority` | `CK_FM_AA_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_approval_authority` | `CK_FM_AA_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| D | `fm_approval_authority_rule` | `CK_FM_AAR_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| D | `fm_approval_authority_rule` | `CK_FM_AAR_STOP` | `` `STOP_AFTER_APPROVAL` in ('Y','N') `` |
| B | `fm_approval_authority_rule` | `CK_FM_AAR_TARGET` | `` `TARGET_TYPE` in ('APPROVAL_LEVEL','ORG_TITLE','ORG_DUTY','APPROVAL_GROUP','FIXED_ACCOUNT') `` |
| B | `fm_approval_group` | `CK_FM_AG_MODE` | `` `ASSIGNMENT_MODE` in ('CANDIDATE','ALL','SEQUENTIAL') `` |
| D | `fm_approval_group` | `CK_FM_AG_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_approval_group_member` | `CK_FM_AGM_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_approval_group_member` | `CK_FM_AGM_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| C | `fm_assignment_incident` | `CK_FM_AI_STATUS` | `` `INCIDENT_STATUS` in ('OPEN','RESOLVED','IGNORED') `` |
| E | `fm_attachment` | `CK_FM_ATTACHMENT_SIZE` | `` `FILE_SIZE` >= 0 `` |
| C | `fm_attachment` | `CK_FM_ATTACHMENT_STATUS` | `` `STATUS` in ('ACTIVE','DELETED') `` |
| E | `fm_attachment_upload_file` | `CK_FM_ATTACHMENT_UPLOAD_FILE_SIZE` | `` `FILE_SIZE` > 0 `` |
| C | `fm_attachment_upload_file` | `CK_FM_ATTACHMENT_UPLOAD_FILE_STATUS` | `` `FILE_STATUS` in ('TEMPORARY','BOUND','DELETED') `` |
| C | `fm_attachment_upload_file` | `CK_FM_ATTACHMENT_UPLOAD_SCAN_STATUS` | `` `SCAN_STATUS` in ('PENDING','CLEAN','INFECTED','FAILED') `` |
| C | `fm_attachment_upload_session` | `CK_FM_ATTACHMENT_UPLOAD_STATUS` | `` `SESSION_STATUS` in ('OPEN','BOUND','EXPIRED','CANCELLED') `` |
| E | `fm_data_action_step` | `CK_FM_DA_STEP_RETRY_COUNT` | `` `RETRY_COUNT` between 0 and 5 `` |
| E | `fm_data_action_step` | `CK_FM_DA_STEP_RETRY_DELAY` | `` `RETRY_DELAY_MILLIS` between 0 and 5000 `` |
| A | `fm_data_source_pool` | `CK_FM_DS_POOL_DB_TYPE` | `` `DB_TYPE` in ('MARIADB','ORACLE','MSSQL') `` |
| E | `fm_data_source_pool` | `CK_FM_DS_POOL_LIMIT` | `` `MAXIMUM_POOL_SIZE` between 1 and 100 and `MINIMUM_IDLE` between 0 and `MAXIMUM_POOL_SIZE` `` |
| D | `fm_data_source_pool` | `CK_FM_DS_POOL_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_document_number_rule` | `CK_FM_DOC_NO_RULE_LENGTH` | `` `SEQUENCE_LENGTH` between 4 and 12 `` |
| B | `fm_document_number_rule` | `CK_FM_DOC_NO_RULE_PERIOD` | `` `PERIOD_TYPE` in ('NONE','YEAR','MONTH') `` |
| D | `fm_document_number_rule` | `CK_FM_DOC_NO_RULE_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_document_sequence` | `CK_FM_DOC_SEQUENCE_CURRENT` | `` `CURRENT_NO` >= 0 `` |
| E | `fm_document_sequence` | `CK_FM_DOC_SEQUENCE_LOCK` | `` `LOCK_VERSION` >= 0 `` |
| E | `fm_employee` | `CK_FM_EMP_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_employee` | `CK_FM_EMP_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_employee_duty` | `CK_FM_ED_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_employee_duty` | `CK_FM_ED_PRIMARY` | `` `IS_PRIMARY` in ('Y','N') `` |
| D | `fm_employee_duty` | `CK_FM_ED_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_employee_org_assignment` | `CK_FM_EOA_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| B | `fm_employee_org_assignment` | `CK_FM_EOA_MANAGER` | `` `MANAGER_SOURCE` in ('ORG_HEAD','PARENT_HEAD','EXPLICIT','NONE') `` |
| E | `fm_employee_org_assignment` | `CK_FM_EOA_MANAGER_REF` | `` `MANAGER_SOURCE` = 'EXPLICIT' and `DIRECT_MANAGER_ASSIGNMENT_ID` is not null or `MANAGER_SOURCE` <> 'EXPLICIT' and `DIRECT_MANAGER_ASSIGNMENT_ID` is null `` |
| D | `fm_employee_org_assignment` | `CK_FM_EOA_PRIMARY` | `` `IS_PRIMARY` in ('Y','N') `` |
| D | `fm_employee_org_assignment` | `CK_FM_EOA_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_form_data` | `CK_FM_FORM_DATA_REV` | `` `REVISION_NO` > 0 and `LOCK_VERSION` >= 0 `` |
| C | `fm_form_data` | `CK_FM_FORM_DATA_STATUS` | `` `DATA_STATUS` in ('DRAFT','SUBMITTED','RETURNED','COMPLETED','REJECTED','CANCELLED') `` |
| C | `fm_form_def` | `CK_FM_FD_STATUS` | `` `STATUS` in ('DRAFT','PUBLISHED','INACTIVE') `` |
| C | `fm_form_version` | `CK_FM_FV_STATUS` | `` `VERSION_STATUS` in ('DRAFT','PUBLISHED','RETIRED') `` |
| A | `fm_notification` | `CK_FM_NOTIFICATION_CHANNEL` | `` `CHANNEL_TYPE` in ('IN_APP','EMAIL') `` |
| E | `fm_notification` | `CK_FM_NOTIFICATION_RETRY` | `` `RETRY_COUNT` >= 0 `` |
| C | `fm_notification` | `CK_FM_NOTIFICATION_STATUS` | `` `DELIVERY_STATUS` in ('PENDING','SENT','FAILED','READ') `` |
| E | `fm_org_approval_level` | `CK_FM_LEVEL_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_org_approval_level` | `CK_FM_LEVEL_HIGHEST` | `` `IS_HIGHEST_LEVEL` in ('Y','N') `` |
| E | `fm_org_approval_level` | `CK_FM_LEVEL_ORDER` | `` `LEVEL_ORDER` >= 0 `` |
| D | `fm_org_approval_level` | `CK_FM_LEVEL_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_org_duty` | `CK_FM_DUTY_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_org_duty` | `CK_FM_DUTY_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| A | `fm_org_duty` | `CK_FM_DUTY_TYPE` | `` `DUTY_TYPE` in ('APPROVAL','REVIEW','NOTIFY') `` |
| E | `fm_org_level_scheme` | `CK_FM_LS_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_org_level_scheme` | `CK_FM_LS_DEFAULT` | `` `IS_DEFAULT` in ('Y','N') `` |
| D | `fm_org_level_scheme` | `CK_FM_LS_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_org_title` | `CK_FM_TITLE_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_org_title` | `CK_FM_TITLE_MANAGER` | `` `IS_MANAGER_TITLE` in ('Y','N') `` |
| D | `fm_org_title` | `CK_FM_TITLE_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_org_unit` | `CK_FM_OU_VERSION` | `` `CURRENT_VERSION_NO` > 0 `` |
| E | `fm_org_unit_head` | `CK_FM_OUH_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_org_unit_head` | `CK_FM_OUH_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| A | `fm_org_unit_head` | `CK_FM_OUH_TYPE` | `` `HEAD_TYPE` in ('HEAD','DEPUTY_HEAD','ACTING_HEAD') `` |
| E | `fm_org_unit_version` | `CK_FM_OUV_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| E | `fm_org_unit_version` | `CK_FM_OUV_DEPTH` | `` `TREE_DEPTH` >= 0 `` |
| D | `fm_org_unit_version` | `CK_FM_OUV_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_org_unit_version` | `CK_FM_OUV_VERSION` | `` `VERSION_NO` > 0 `` |
| D | `fm_org_unit_version` | `CK_FM_OUV_VIRTUAL` | `` `IS_VIRTUAL` in ('Y','N') `` |
| D | `fm_process_category` | `CK_FM_PC_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| C | `fm_process_def` | `CK_FM_PD_STATUS` | `` `STATUS` in ('DRAFT','PUBLISHED','INACTIVE') `` |
| C | `fm_process_instance` | `CK_FM_PI_STATUS` | `` `INSTANCE_STATUS` in ('RUNNING','COMPLETED','REJECTED','CANCELLED','TERMINATED','SUSPENDED') `` |
| D | `fm_process_start_policy` | `CK_FM_PSP_ALLOW` | `` `ALLOW_START` in ('Y','N') `` |
| B | `fm_process_start_policy` | `CK_FM_PSP_SUBJECT` | `` `SUBJECT_TYPE` in ('ALL','ACCOUNT','ORG_UNIT','APPROVAL_GROUP') `` |
| E | `fm_process_start_proxy` | `CK_FM_START_PROXY_ACCOUNT` | `` `PRINCIPAL_ACCOUNT` <> `PROXY_ACCOUNT` `` |
| E | `fm_process_start_proxy` | `CK_FM_START_PROXY_DATE` | `` `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| B | `fm_process_start_proxy` | `CK_FM_START_PROXY_SCOPE` | `` `SCOPE_TYPE` in ('ALL','PROCESS') `` |
| D | `fm_process_start_proxy` | `CK_FM_START_PROXY_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_process_system_task` | `CK_FM_PST_TIMEOUT` | `` `TIMEOUT_MS` between 100 and 10000 `` |
| B | `fm_process_system_task` | `CK_FM_PST_TYPE` | `` `TASK_TYPE` = 'GROOVY' `` |
| C | `fm_process_version` | `CK_FM_PV_STATUS` | `` `VERSION_STATUS` in ('DRAFT','PUBLISHED','RETIRED') `` |
| E | `fm_system_task_attempt` | `CK_FM_STA_GENERATION` | `` `GENERATION` > 0 and `ATTEMPT_NO` > 0 `` |
| C | `fm_system_task_attempt` | `CK_FM_STA_STATUS` | `` `STATUS` in ('RUNNING','SUCCEEDED','FAILED','ABANDONED','CANCELLED') `` |
| E | `fm_system_task_execution` | `CK_FM_STE_GENERATION` | `` `GENERATION` >= 0 and `ATTEMPT_NO` >= 0 `` |
| E | `fm_system_task_execution` | `CK_FM_STE_PARENT` | `` `PARENT_INVOCATION_ID` <> `INVOCATION_ID` `` |
| C | `fm_system_task_execution` | `CK_FM_STE_STATUS` | `` `STATUS` in ('READY','RUNNING','SUCCEEDED','FAILED','CANCELLED') `` |
| B | `fm_system_task_execution` | `CK_FM_STE_TYPE` | `` `TASK_TYPE` in ('GROOVY','DATA_ACTION') `` |
| E | `fm_system_task_incident_action` | `CK_FM_STIA_CHANGE` | `` `ACTION_TYPE` = 'STATUS' and `FROM_STATUS` <> `TO_STATUS` and `EXPECTED_GENERATION` is null and `TARGET_INVOCATION_ID` is null and `REQUEST_SHA256` is null or `ACTION_TYPE` = 'RETRY' and `FROM_STATUS` = 'OPEN' and `TO_STATUS` = 'OPEN' and `EXPECTED_GENERATION` is not null and `EXPECTED_GENERATION` > 0 and `TARGET_INVOCATION_ID` is null and `REQUEST_SHA256` is null or `ACTION_TYPE` = 'RECALCULATE' and `FROM_STATUS` = 'OPEN' and `TO_STATUS` = 'IGNORED' and `EXPECTED_GENERATION` is not null and `EXPECTED_GENERATION` > 0 and `TARGET_INVOCATION_ID` is not null and `REQUEST_SHA256` is not null `` |
| C | `fm_system_task_incident_action` | `CK_FM_STIA_FROM` | `` `FROM_STATUS` in ('OPEN','RESOLVED','IGNORED') `` |
| E | `fm_system_task_incident_action` | `CK_FM_STIA_SEQUENCE` | `` `ACTION_NO` > 0 `` |
| C | `fm_system_task_incident_action` | `CK_FM_STIA_TO` | `` `TO_STATUS` in ('OPEN','RESOLVED','IGNORED') `` |
| A | `fm_task_action` | `CK_FM_TASK_ACTION_TYPE` | `` `ACTION_TYPE` in ('SUBMIT','APPROVE','REJECT','RETURN','RESUBMIT','WITHDRAW','CANCEL','TRANSFER','DELEGATE','RESOLVE','ADD_SIGN','ADD_SIGN_COMPLETE','PARALLEL_ADD_SIGN_START','PARALLEL_ADD_SIGN_AGREE','PARALLEL_ADD_SIGN_DISAGREE','PARALLEL_ADD_SIGN_COMPLETE','PARALLEL_ADD_SIGN_CANCEL','PARALLEL_ADD_SIGN_REASSIGN','COMMENT','ADMIN_REASSIGN','TERMINATE') `` |
| E | `fm_task_assignment_rule` | `CK_FM_TAR_MAX` | `` `MAX_RESULTS` between 1 and 1000 `` |
| A | `fm_task_assignment_rule` | `CK_FM_TAR_RESOLVER` | `` `RESOLVER_TYPE` in ('FIXED_ACCOUNT','APPROVAL_GROUP','INITIATOR_ORG_HEAD','PARENT_ORG_HEAD','NEXT_HIGHER_LEVEL_HEAD','TARGET_LEVEL_HEAD','LEVEL_HEAD_CHAIN','ROOT_ORG_HEAD','DIRECT_MANAGER','MANAGER_CHAIN','ORG_TITLE','ORG_DUTY','APPROVAL_AUTHORITY','FORM_ACCOUNT_FIELD','FORM_ACCOUNT_FIELD_MANAGER') `` |
| D | `fm_task_assignment_rule` | `CK_FM_TAR_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| C | `fm_task_assignment_snapshot` | `CK_FM_TAS_STATUS` | `` `RESOLUTION_STATUS` in ('RESOLVED','INCIDENT','SUPERSEDED') `` |
| B | `fm_task_assignment_snapshot_dtl` | `CK_FM_TASD_TYPE` | `` `RESULT_TYPE` in ('ASSIGNEE','CANDIDATE','DELEGATE') `` |
| E | `fm_task_parallel_add_sign` | `CK_FM_TPAS_COUNTS` | `` `TOTAL_COUNT` between 1 and 20 and `COMPLETED_COUNT` between 0 and `TOTAL_COUNT` and `AGREE_COUNT` >= 0 and `DISAGREE_COUNT` >= 0 and `AGREE_COUNT` + `DISAGREE_COUNT` = `COMPLETED_COUNT` `` |
| C | `fm_task_parallel_add_sign` | `CK_FM_TPAS_STATUS` | `` `STATUS` in ('WAITING','COMPLETED','CANCELLED') `` |
| C | `fm_task_parallel_add_sign_member` | `CK_FM_TPASM_STATUS` | `` `STATUS` in ('PENDING','AGREED','DISAGREED','REASSIGNED','CANCELLED') `` |
| B | `fm_task_policy` | `CK_FM_TP_COMMENT` | `` `COMMENT_REQUIRED` in ('NEVER','ALWAYS','ON_REJECT_RETURN') `` |
| E | `fm_task_policy` | `CK_FM_TP_DUE_HOURS` | `` `DUE_HOURS` is null or `DUE_HOURS` between 1 and 8760 `` |
| B | `fm_task_policy` | `CK_FM_TP_DUP` | `` `DUPLICATE_POLICY` in ('KEEP_EACH_LEVEL','MERGE_CONSECUTIVE','SKIP_ALREADY_APPROVED') `` |
| B | `fm_task_policy` | `CK_FM_TP_MODE` | `` `ASSIGNMENT_MODE` in ('ASSIGNEE','CANDIDATE','ALL','SEQUENTIAL','APPLICANT_CORRECTION') `` |
| E | `fm_task_policy` | `CK_FM_TP_PARALLEL_MAX` | `` `PARALLEL_ADD_SIGN_MAX_MEMBERS` between 1 and 20 `` |
| D | `fm_task_policy` | `CK_FM_TP_PARALLEL_YN` | `` `ALLOW_PARALLEL_ADD_SIGN` in ('Y','N') and `PARALLEL_ADD_SIGN_COMMENT_REQUIRED` in ('Y','N') `` |
| E | `fm_task_policy` | `CK_FM_TP_REMINDER_HOURS` | `` `REMINDER_BEFORE_HOURS` is null or `DUE_HOURS` is not null and `REMINDER_BEFORE_HOURS` >= 0 and `REMINDER_BEFORE_HOURS` < `DUE_HOURS` `` |
| B | `fm_task_policy` | `CK_FM_TP_SELF` | `` `SELF_APPROVAL_POLICY` in ('ALLOW','SKIP_TO_NEXT','REQUIRE_ALTERNATE','INCIDENT') `` |
| D | `fm_task_policy` | `CK_FM_TP_YN` | `` `ALLOW_REJECT` in ('Y','N') and `ALLOW_RETURN` in ('Y','N') and `ALLOW_TRANSFER` in ('Y','N') and `ALLOW_ADD_SIGN` in ('Y','N') `` |
| D | `fm_tenant` | `CK_FM_TENANT_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_tenant_account` | `CK_FM_TA_DATE` | `` `EFFECTIVE_TO` is null or `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_tenant_account` | `CK_FM_TA_DEFAULT` | `` `IS_DEFAULT` in ('Y','N') `` |
| D | `fm_tenant_account` | `CK_FM_TA_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |
| E | `fm_workflow_delegation` | `CK_FM_WD_ACCOUNT` | `` `PRINCIPAL_ACCOUNT` <> `DELEGATE_ACCOUNT` `` |
| E | `fm_workflow_delegation` | `CK_FM_WD_DATE` | `` `EFFECTIVE_TO` > `EFFECTIVE_FROM` `` |
| D | `fm_workflow_delegation` | `CK_FM_WD_REDELEGATE` | `` `ALLOW_REDELEGATE` in ('Y','N') `` |
| B | `fm_workflow_delegation` | `CK_FM_WD_SCOPE` | `` `SCOPE_TYPE` in ('ALL','PROCESS','APPROVAL_GROUP') `` |
| D | `fm_workflow_delegation` | `CK_FM_WD_STATUS` | `` `STATUS` in ('ACTIVE','INACTIVE') `` |

## 唯讀重查

```sql
SELECT t.TABLE_NAME, c.CONSTRAINT_NAME, c.CHECK_CLAUSE
FROM information_schema.TABLES t
LEFT JOIN information_schema.CHECK_CONSTRAINTS c
  ON c.CONSTRAINT_SCHEMA = t.TABLE_SCHEMA AND c.TABLE_NAME = t.TABLE_NAME
WHERE t.TABLE_SCHEMA = DATABASE()
  AND t.TABLE_TYPE = 'BASE TABLE'
  AND LEFT(t.TABLE_NAME, 3) = 'fm_'
ORDER BY t.TABLE_NAME, c.CONSTRAINT_NAME;
```
