# 08 API 規格

第 1～6 節的 REST 風格路徑是早期概念設計，**不是現行可呼叫的端點**。目前主檔、表單及流程設計器使用 `/api/FM_PROG...` Program Controller；流程 Runtime 與營運 API 使用 `/api/fm/...`。呼叫時須遵守各 Controller 的登入與 Tenant 驗證規則。

現行端點範例：員工 `POST /api/FM_PROG002D0001/findPage`、組織 `POST /api/FM_PROG002D0002/tree`、表單設計器 `POST /api/FM_PROG005D0001/load`、流程設計器 `POST /api/FM_PROG004D0001/version/publish`。完整操作請以對應 Controller 與前端呼叫程式為準。

流程發布 `POST /api/FM_PROG004D0001/version/publish` 的請求範例為 `{"oid":"版本OID","expectedLockVersion":3,"initiatorAccount":"tester","formData":{"amount":1000}}`。有啟用指派規則時必須提供測試帳號與表單物件，無須欄位時使用 `{}`。後端以 `form` 包裝資料，逐條檢查啟用規則。發布必須傳入儲存草稿回應中同一 OID 的 `lockVersion` 作為 `expectedLockVersion`。僅傳 oid 的舊客戶端須同步更新。

Data Action 預覽 `POST /api/FM_PROG006D0002/{actionId}/versions/{versionNo}/preview` 使用已儲存草稿。請求範例為 `{"tenantId":"A01","lockVersion":0,"request":{},"commit":false}`。路徑的 `versionNo` 為草稿版號，`lockVersion` 取自同一次載入或儲存的主檔。兩者用途不同，同一草稿每次另存均可能改變主檔鎖定版本。缺少或傳入過期的鎖定版本會拒絕預覽，舊版設計器需同步更新。

Data Action 發布 `POST /api/FM_PROG006D0002/publish` 須傳入同一次載入或儲存回應中的主檔 `oid` 與 `lockVersion`，例如 `{"oid":"主檔OID","lockVersion":5}`。畫面修改須先儲存。版本缺漏或不符時拒絕發布，請重新載入核對草稿，避免自動重試發布他人修改的內容。

表單設計器 `FM_PROG005D0001` 的 `/version/save-draft` 與 `/version/publish` 均須傳入 `expectedContentSha256`。儲存時使用載入的草稿 `contentSha256`，發布時使用剛儲存成功的同一版本回傳值。版本不符須重新載入並核對內容。

## 1. Tenant／Employee

```text
GET    /tenants/current
GET    /employees
POST   /employees
GET    /employees/{employeeId}
PUT    /employees/{employeeId}
POST   /employees/{employeeId}/deactivate
GET    /employees/{employeeId}/org-assignments
PUT    /employees/{employeeId}/org-assignments
POST   /employees/{employeeId}/manager-preview
```

## 2. Approval Level／Organization

```text
GET    /org-level-schemes
POST   /org-level-schemes
PUT    /org-level-schemes/{schemeId}
POST   /org-level-schemes/{schemeId}/validate
GET/POST/PUT /org-units/{orgUnitId}/titles
GET/POST/PUT /org-units/{orgUnitId}/duties
GET    /org-units/tree?effectiveAt=
POST   /org-units
GET    /org-units/{orgUnitId}
PUT    /org-units/{orgUnitId}
POST   /org-units/{orgUnitId}/deactivate
GET    /org-units/{orgUnitId}/versions
POST   /org-units/tree-move-preview
POST   /org-units/tree-move
GET    /org-units/{orgUnitId}/heads
PUT    /org-units/{orgUnitId}/heads
```

Move request 必須含 rootOrgUnitId、newParentOrgUnitId、newSortNo、expectedVersionNo、effectiveFrom。

## 3. Group／Delegation

```text
GET/POST/PUT /approval-groups
PUT          /approval-groups/{id}/members
GET/POST/PUT /delegations
POST         /delegations/{id}/deactivate
```

## 4. Form

```text
GET/POST      /forms
GET/PUT       /forms/{formId}
POST          /forms/{formId}/versions
POST          /forms/{formId}/versions/{versionNo}/validate
POST          /forms/{formId}/versions/{versionNo}/publish
POST          /form-data
GET/PUT       /form-data/{formDataId}
POST          /form-data/{formDataId}/attachments
DELETE        /form-data/{formDataId}/attachments/{attachmentId}
```

## 5. Approval Authority

```text
GET/POST/PUT /approval-authorities
PUT          /approval-authorities/{id}/rules
POST         /approval-authorities/{id}/preview
```

## 6. Process Designer

```text
GET/POST      /processes
GET/PUT       /processes/{processDefId}
POST          /processes/{processDefId}/versions
PUT           /processes/{processDefId}/versions/{versionNo}/task-policies
POST          /processes/{processDefId}/versions/{versionNo}/validate
POST          /processes/{processDefId}/versions/{versionNo}/publish
POST          /assignment-resolver/preview
```

## 7. Request／Task

目前已實作的最小正式起單 API：

```text
POST   /api/fm/requests/start/tenants
POST   /api/fm/requests/start/applicants
POST   /api/fm/requests/start/catalog
POST   /api/fm/requests/start/load
POST   /api/fm/requests/submit
POST   /api/fm/requests/tasks/inbox
POST   /api/fm/requests/tasks/load
POST   /api/fm/requests/tasks/action
POST   /api/fm/requests/tasks/transfer-options
POST   /api/fm/requests/tasks/transfer
POST   /api/fm/requests/tasks/delegate
POST   /api/fm/requests/tasks/resolve
POST   /api/fm/requests/tasks/add-sign-options
POST   /api/fm/requests/tasks/add-sign
POST   /api/fm/requests/tasks/complete-add-sign
POST   /api/fm/requests/tasks/parallel-add-sign-options
POST   /api/fm/requests/tasks/start-parallel-add-sign
POST   /api/fm/requests/tasks/complete-parallel-add-sign
POST   /api/fm/requests/tasks/cancel-parallel-add-sign
POST   /api/fm/requests/tasks/parallel-add-sign-detail
POST   /api/fm/requests/mine
POST   /api/fm/requests/mine/load
POST   /api/fm/requests/mine/diagram
POST   /api/fm/requests/mine/withdraw
POST   /api/fm/requests/mine/cancel
```

`/api/fm/requests/submit` 的 body 必須包含 `processVersionNo`，值取自
`/api/fm/requests/start/load` 回傳的同名欄位。送出時若流程已發布新版，
後端會拒絕該請求，使用者須重新載入起單頁並檢視新版流程。

- `start/tenants` 依 Security Context 回傳登入者有效且啟用的 Tenant membership，不接受帳號參數。
- NEW-036 統一內部流程帳號。追蹤、個人流程歷史與監控使用 `ownerAccount`（表單擁有人）及 `initiatorAccount`（實際發起人）。待辦、起單載入結果中的申請人使用 `ownerAccount`。前端與後端須同步部署，舊版回應欄位不再提供。
- 起單目錄、載入及送出請求的頂層欄位改為 `ownerAccount`，仍接受舊名 `applicantAccount`。請只傳其中一個。實際發起人由後端依登入身分判定。表單內容的 `applicantAccount`、Groovy、流程變數、既有稽核資料與外部 API 契約不變。
- `start/catalog` 以 `X-FlowMint-Tenant` header 與 body 的 `ownerAccount`，回傳同時通過 Tenant membership、在職、代起單、起單政策、已發布版本及表單綁定檢查的流程。
- `start/catalog`、`start/load` 與 `submit` 必須以 `X-FlowMint-Tenant` header 指定 Tenant，body 不接受 `tenantId`。
- `submit` 必須提供 `Idempotency-Key` header。重試時依首次起單的 `SUBMIT` 快照比對表單內容，補件或簽核修改不改變比對基準。相同 key 與原請求重送時回傳原流程識別碼與目前狀態，沿用 key 改送不同內容時拒絕。若無法取得唯一的起單快照，拒絕重試，不新增流程。
- 內部 `submit` 的實際發單人由 Security Context 取得。登入者 `abc` 代 `xxx` 發單時，請求只指定申請人，後端會檢查代起單授權。以下只列身分相關欄位，省略其他必填參數。

  ```json
  {
    "ownerAccount": "xxx",
    "formData": {
      "applicantAccount": "xxx"
    }
  }
  ```

  頂層 `ownerAccount` 必填，舊版頂層別名與新名稱擇一使用。巢狀的 `formData.applicantAccount` 是表單系統欄位，可以和頂層 `ownerAccount` 同時出現，非空白時必須一致。單獨傳巢狀欄位不能取代頂層參數。申請追蹤回傳 `ownerAccount = xxx`、`initiatorAccount = abc`。詳見[表單取值順序](04-流程與表單規格.md#request-accounts)。
- 未提供流程實例刪除 API。
- `tasks/inbox` 只回傳登入者為 assignee 或 candidate 的有效待辦；Tenant 與登入帳號不可由 body 覆寫。
- `tasks/load` 回傳唯讀 Form.io 表單、送單資料、節點政策、合法退回目標及歷次稽核動作，並重新檢查 Task 權限。
- `tasks/action` 目前接受 `APPROVE`、`RETURN`、`REJECT`、`RESUBMIT`。送出 `formData` 時須一併傳入待辦詳情的 `formRevisionNo`，補件重送須提供兩者。駁回及退回必須傳入 `formRevisionNo`，且不得附帶 `formData`。必填版次缺少或與目前版次不符時，請重新載入待辦並確認內容後再操作。
- 待辦核准或補件涉及新增附件時另傳 `uploadSessionId`，`formData` 內原位置須列出保留與新增的附件 ID。只移除舊檔時可省略批次。退回目標必須是同一流程已完成的前置 User Task；駁回會終止 Flowable instance；成功的動作會建立不可變表單快照與 `fm_task_action`。
- `tasks/transfer-options` 只對目前可處理且節點允許轉派的 Task 回傳同 Tenant 有效員工；`tasks/transfer` 會再次檢查 Task 權限、`ALLOW_TRANSFER`、目標員工與 Tenant membership，移除原候選人並設定新 assignee，同時建立 `TRANSFER` Action 與新的 Assignment Snapshot。
- `tasks/delegate` 只能使用既有且有效的期間代理授權，支援 `ALL`、指定 `PROCESS`，以及符合目前流程版本與 Task 節點啟用 Assignment Rule 的 `APPROVAL_GROUP` scope；透過 Flowable `delegateTask` 保留原 owner。`tasks/resolve` 只允許目前代理人回覆待處理的代理工作，透過 `resolveTask` 將 Task 還給 owner。代理中的 Task 不可直接核准、退回、駁回或重送。
- `tasks/add-sign` 首版提供循序前加簽：僅在 Task Policy `ALLOW_ADD_SIGN=Y` 時，由目前處理人選擇同 Tenant 有效員工；Flowable Task 保留原 owner 並交給加簽人。加簽人只能呼叫 `tasks/complete-add-sign` 留下意見並把 Task 還給原處理人，不能直接核決流程。兩步均保存 Assignment Snapshot、表單快照與獨立 Action。
- `APPROVAL_GROUP` 的 `CANDIDATE`、`ALL`、`SEQUENTIAL` 分別對應共用候選、並行全員會簽及依成員優先序逐一簽核。流程發布時會驗證節點 Task Policy 的派送方式必須與啟用群組的 `ASSIGNMENT_MODE` 一致；不存在、停用、無效設定或模式不一致均拒絕發布。
- `mine` 回傳登入者本人申請或由登入者代發起的流程，包含狀態與目前 User Task 名稱。
- `mine/load` 僅允許表單 Owner 或實際發起人查看，回傳完整 Action 軌跡及各次不可變表單快照。
- `mine/withdraw` 僅允許表單 Owner 撤回 `RUNNING` 流程，原因必填；成功時終止 Flowable instance，將流程與表單狀態轉為 `CANCELLED`，並建立不可變 `WITHDRAW` 快照與 Action。
- `mine/cancel` 僅允許流程的實際發起人取消 `RUNNING` 流程，主要用於代申請；成功時同樣轉為 `CANCELLED`，但稽核 Action 明確記為 `CANCEL`，不與申請人的 `WITHDRAW` 混用。

以下為早期 REST 風格設計草案，**目前不是 Controller 提供的正式 API**：

```text
GET    /request-catalog
POST   /requests
GET    /requests/mine
GET    /requests/{businessKey}
POST   /requests/{businessKey}/submit
POST   /requests/{businessKey}/resubmit
POST   /requests/{businessKey}/withdraw

GET    /tasks/inbox
GET    /tasks/{taskId}
POST   /tasks/{taskId}/approve
POST   /tasks/{taskId}/reject
POST   /tasks/{taskId}/return
POST   /tasks/{taskId}/transfer
POST   /tasks/{taskId}/delegate
POST   /tasks/{taskId}/resolve
POST   /tasks/{taskId}/add-sign
```

## 8. Operations

以下為早期 REST 風格設計草案，**目前不是 Controller 提供的正式 API**：

```text
GET    /operations/process-instances
GET    /operations/process-instances/{id}
GET    /operations/incidents
POST   /operations/incidents/{id}/retry
POST   /operations/tasks/{taskId}/reassign
POST   /operations/process-instances/{id}/terminate
GET    /operations/audit
```

Resolver 建立 Task 時若無法解析簽核人，Runtime 必須保留未指派 Task 並建立 `OPEN` Assignment Incident，不可因直接回滾而遺失異常證據。Incident 與 Task 以 Tenant、Process Instance、Task ID 及 Task Definition Key 關聯；後續 Retry／Reassign／Terminate 只能由流程營運管理權限執行並要求理由。

目前正式提供 `POST /api/fm/operations/process-instances`、`POST /api/fm/operations/process-instances/load`、`POST /api/fm/operations/reports/summary`、`POST /api/fm/operations/incidents`、`POST /api/fm/operations/incidents/reassign-options`、`POST /api/fm/operations/incidents/reassign`、`POST /api/fm/operations/incidents/retry` 與 `POST /api/fm/operations/process-instances/terminate`。全部只接受 server-side `X-FlowMint-Tenant`，並限系統管理員或 `FLOWMINT_OPERATIONS` 角色。Reassign options 只回傳同 Tenant 且員工與 membership 均在有效期間的帳號。Reassign 只處理仍為 `OPEN` 且 Task category 與 Incident ID 相符的紀錄。Retry 重新執行原流程版本與節點的啟用 Assignment Rules，只有成功解析並恢復 Task 指派後才關閉 Incident。Reassign／Retry 均建立 Assignment Snapshot、不可變表單快照及 `ADMIN_REASSIGN` Action，並以 `OPEN` 條件更新避免重複處理。Terminate 只處理 `RUNNING` 流程，建立 `TERMINATE` 快照與 Action、終止 Flowable instance、將業務流程轉為 `TERMINATED`、表單轉為 `CANCELLED`，並把同流程其餘 `OPEN` Incident 標為 `IGNORED`。

高風險 POST 必須包含 reason 及 idempotency key。

## 9. HTTP

下列狀態碼是早期 REST 設計目標，不能當成現行所有 Controller 的回應契約。現行 `/api/fm/requests` 控制器將業務結果包在 `DefaultControllerJsonResultObj`，成功與捕捉到的業務例外路徑均以 `ResponseEntity.ok(...)` 回傳；呼叫端須檢查回應內容，不能只看 HTTP 200。認證過濾器等控制器外的錯誤仍可能回傳其他 HTTP 狀態。

- Query success：200。
- Create：201。
- Mutation：200；非同步才用 202。
- Validation：400。
- Unauthenticated：401。
- Forbidden：403。
- Not found／跨 Tenant：404。
- State or optimistic conflict：409。
- Unprocessable assignment incident：422。

