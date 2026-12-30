# FlowMint 功能參考

[FlowMint 首頁](README.md) · [操作手冊](README-usage.md) · [功能參考](README-features.md) · [安裝與部署](README-setup.md)

[主要功能](#主要功能) · [完整功能說明](#完整功能說明) · [文件索引](#文件索引)

## 主要功能

### 多租戶與組織

- Tenant 資料邊界與帳號 membership。
- 員工、部門、職稱、職級與部門職務。
- 組織版本、部門樹與主要任職。
- 主要主管（HEAD）、副主管（DEPUTY）、代理主管（ACTING）與直屬主管關係。
- 防止主管循環與跨 Tenant 資料存取。

### 簽核人解析

- 固定帳號與簽核群組。
- 申請人部門主管、上層主管與指定職級主管。
- 直屬主管與主管鏈。
- 部門職稱、部門職務與核決權限。
- 簽核人解析預覽（Resolver Preview）、解析路徑及指派快照。
- 找不到簽核人時建立 Assignment Incident，不遺失異常證據。

### 表單與資料動作

- Form.io 表單設計、版本及發布。
- Grid／Data Grid 品項明細。
- 節點欄位 Hidden／Read／Edit 政策。
- 表單自訂 JavaScript lifecycle。
- Data Action 與外部資料來源連線池。
- SQL 參數、結果 mapping、逾時與安全限制。
- 發布後版本不可變，Runtime 固定使用已發布版本。

### BPMN 與流程設計

- BPMN 流程設計、版本、發布與驗證。
- User Task Policy 與 Assignment Rule。
- 單人、候選人、全員會簽與循序簽核。
- 自我簽核及重複簽核人政策。
- 節點駁回、退回、轉派、加簽與意見必填政策。
- Task SLA 處理期限與提前提醒設定。
- Exclusive、Inclusive、Parallel Gateway 與受控分流條件。
- Data Action System Task 固定執行已發布資料動作，支援受控 request／response mapping。
- Groovy System Task 支援契約、mapping、CHECK、Preview、發布編譯、非同步 Runtime 與失敗 Incident 維運。
- 右側「配置說明」提供依操作順序編排的 14 個可搜尋主題，並可依目前節點開啟相關說明。

### 流程 Runtime

- 草稿、起單與代申請授權。
- Idempotency Key 防止重複送單。
- 我的申請、我的待辦與已辦。
- 我的流程紀錄依登入帳號彙整本人申請、實際發起及具 Task Action 的簽核流程，同一流程只顯示一筆。
- 核准、駁回、退回與補件重送。
- 申請人撤回與實際發起人取消。
- Task Transfer。
- Delegation／Resolve 與期間代理授權。
- 循序前加簽與完成加簽。
- 平行加簽、批次回覆與取消；所有成員回覆後由原簽核人核決。
- 正常待辦及平行加簽成員的管理員改派。
- Approval Group 多人模式。
- 不可變表單快照、指派快照及 Task Action 稽核軌跡。
- 共用正式單據編號，與內部 `businessKey`、冪等鍵分離。
- 申請詳情顯示目前關卡、等待簽核人及完整 BPMN 流程進度。

### Workspace、申請中心與附件

- Workspace 提供待辦、申請及通知摘要，起單導向獨立申請中心。
- Workspace 提供「我的流程紀錄」快捷入口，完整查詢位於 `/fm_prog007d0004`。
- 申請中心依 Tenant 級流程分類 metadata 顯示可發起流程，支援搜尋、分類及受控代申請人選擇。
- 獨立填單頁負責 Form.io、Custom JavaScript、Data Action、附件與冪等送出生命週期。
- 附件採 Upload Session 暫存，正式送單時同交易綁定流程；支援欄位限制、驗證下載及孤兒檔案隔離清理。
- 申請詳情與待辦共用正式附件 metadata，表單欄位和附件清單顯示相同檔名、大小及下載內容。

### 通知與 Email

- Workspace 站內通知中心。
- 後端提供單筆已讀、全部已讀與未讀統計 API；Workspace 畫面目前只提供單筆已讀操作，尚無「全部已讀」按鈕。
- 待辦指派、流程完成、駁回、取消通知。
- 即將到期與逾時通知。
- 穩定事件 ID 與資料庫去重。
- 郵件 Outbox 與排程寄送。
- 通知範本管理／FreeMarker 通知範本。
- Email 寄送成功、延遲重試與第三次失敗後永久 `FAILED` 狀態同步。

### 營運與稽核

- Assignment Incident 查詢、Retry、Reassign 與 Terminate。
- 流程實例監控、狀態及關鍵字查詢。
- 後端分頁與 `%`、`_` 搜尋字元 escape。
- 目前節點、流程耗時、最近期限與逾時數量。
- 任務動作時間軸與歷次表單快照。
- Tenant-scoped 完整稽核明細。

<a id="report-tour"></a>

### 營運報表

財務核准後，這張請購單也會列入完成統計。下圖將查詢區間設為測試當日，當天起單 1 筆、完成 1 筆，報表顯示平均完成時間為 2 分鐘。

[![流程營運報表，顯示當日請購單起單量、完成量、完成率與平均耗時](backend/doc/pic/operations-report.png)](backend/doc/pic/operations-report.png)

- 流程狀態統計與平均完成耗時。
- 逾時與未來 24 小時內到期 Task。
- 每日起單量、完成量及當日平均耗時。
- 依流程定義統計起單量、完成率與平均耗時。
- User Task 節點平均及最長處理時間排名。
- 日期區間預設 30 天，最大 366 天。

### AI 簽核解說精靈

- 「AI Provider（`FM_PROG010D0001`）」管理 Tenant-scoped OpenAI、Gemini、Groq 與 OpenRouter Provider。
- API Key 使用 AES-GCM 加密保存，管理畫面只顯示遮罩值，並提供受控 Provider 連線測試。
- 正式待辦可由目前合法處理人主動選擇 Provider 執行 AI 解說，不點擊就不呼叫外部服務。
- Context 只包含受控表單欄位、流程資料及已保存簽核歷史，排除密碼、Token、SQL、Script 與連線設定。
- 分析結果使用 Content Hash、Generation、快取與 append-only access ledger，保存受控錯誤碼、Token 用量及耗時。
- AI 只提供摘要、風險、問題與參考建議，不修改表單、不執行核准，也不取代 Resolver 或簽核責任。
- 第一版不解析附件內容；真實 Provider Key、多帳號權限及密鑰遮罩瀏覽器 E2E 尚待完成。

### 外部系統 API 與流程拋單

- 「外部 API Client（`FM_PROG010D0002`）」管理 Tenant-scoped API Client、Scope、來源 IP、期限、配額與狀態。
- API Key 僅在簽發或輪替時顯示一次，資料庫保存安全雜湊；管理畫面只顯示遮罩資訊。
- 外部請求經 Key、Client、Scope、IP、期限與配額驗證，並保存 Request Audit 與受控錯誤碼。
- 外部發單使用 Idempotency Key 與 Request Ledger，重試不會重複建立流程。
- 提供外部流程狀態查詢；Tenant、Client 與可用流程範圍均由後端強制限制。
- 「外部 API 說明（`FM_PROG010D0003`）」提供獨立說明頁，依 Springdoc OpenAPI 契約顯示可用端點。

## 完整功能說明

本節整理平台功能。IT 人員可運用這些能力配置請購單、費用申請、出差申請等企業流程。

### 1. 登入、身分與 Tenant 邊界

- 提供帳號管理、登入、登出、Session、Cookie、CSRF 與系統管理功能。
- 前端頁面具有登入 middleware；未登入導向登入頁，缺少 Program 權限導向無權限頁。
- 操作者一律由 Spring Security Context 取得，API 不接受前端冒用其他登入帳號。
- Runtime 以 `X-FlowMint-Tenant` 指定操作 Tenant，後端再確認登入者具有啟用且在有效期間內的 membership。
- 同一帳號可加入多個 Tenant；起單入口只列出該帳號目前可用的 Tenant。
- Tenant、登入帳號、系統時間等 server context 優先於 request body，同名參數不能由前端覆寫。
- 所有 FlowMint 業務查詢、異動、快照與營運資料都包含 `TENANT_ID` 條件；跨 Tenant 資料以禁止存取或找不到處理。
- 系統角色、FlowMint Tenant membership、流程業務角色三者分離；組織職稱或簽核身分不會自動取得後台 Program 權限。

### 2. Tenant 管理（`FM_PROG001D0001`）

- 建立、查詢、修改 FlowMint Tenant 基本資料。
- 維護 Tenant 代碼、名稱、狀態、有效期間與稽核欄位。
- Tenant 是員工、組織、表單、流程、Runtime、通知及營運資料的最高業務邊界。
- 相同業務編號可以存在不同 Tenant，但同一 Tenant 內仍受唯一性規則限制。
- Tenant 停用或 membership 失效後，起單目錄及 Runtime 不再開放使用。
- Program registration SQL 只註冊頁面與選單，不會自動把 Tenant 管理權限授予角色。

### 3. 員工與任職管理（`FM_PROG002D0001`）

- 維護員工編號、姓名、登入帳號、Email、狀態及有效期間。
- 支援新增、查詢、編輯與停用；停用不刪除已被歷史流程引用的資料。
- 一位員工可有多筆部門任職，區分主要任職 `PRIMARY` 與兼任 `CONCURRENT`。
- 任職資料包含部門、職稱、有效期間等資訊；同一有效時間點只能有一筆主要任職。
- 起單政策與組織 Resolver 以申請人的有效任職為基礎。
- 支援設定直屬主管，主管必須是同 Tenant 的有效員工。
- 提供主管預覽，在保存前檢視實際主管解析結果。
- 防止自我主管及循環主管鏈，例如 A 管 B、B 又回頭管 A。
- 起單、轉派、加簽、代理與管理員 Reassign 都會在執行當下重新驗證員工及 membership。

### 4. 部門與組織樹（`FM_PROG002D0002`）

- 支援 `ROOT`、`DEPARTMENT`、`VIRTUAL` 組織單位類型。
- 維護父子關係、排序、狀態、有效期間與版本。
- 同時提供清單頁與樹狀瀏覽／編輯頁。
- 可依 `effectiveAt` 查詢指定時間點有效的組織樹。
- 支援樹節點搬移 Preview，先驗證 root、new parent、排序、生效日及 expected version。
- 正式搬移使用 `expectedVersionNo` 防止多人同時編輯互相覆蓋。
- 防止把節點移到自己或自己的子孫下，避免部門樹循環。
- 停用及改組不抹除舊版本，歷史指派仍由快照保留當時證據。
- Resolver 可沿父部門路徑查找本部門主管、上層主管、指定層級主管與根組織主管。

### 5. 組織簽核層級（`FM_PROG002D0003`）

- 建立 Tenant 專屬簽核層級方案，配置由低至高的組織層級與排序。
- 支援建立、修改、查詢及方案驗證。
- 驗證層級順序、重複設定與必要欄位。
- 提供「下一個較高層級」「指定層級」「層級主管鏈」Resolver 的正式依據。
- 不綁定課、科、部、處等固定名稱，可適應台灣、中國大陸及不同企業組織結構。

### 6. 組織職稱（`FM_PROG002D0004`）

- 在 Tenant 內維護職稱主檔、狀態及有效期間。
- 職稱可配置到員工任職資料。
- `ORG_TITLE` Resolver 可在指定組織範圍內尋找特定職稱的有效人員。
- 核決權限規則命中後也可導向指定組織職稱。
- 職稱只代表組織資料，例如「經理」，不等於 系統管理角色。

### 7. 部門主管（`FM_PROG002D0005`）

- 逐部門配置正式主管 `HEAD`、副主管 `DEPUTY_HEAD`、代理主管 `ACTING_HEAD`。
- 每筆關係包含人員、主管類型、順序與有效期間。
- 主管解析同時檢查部門、員工、任職、狀態、有效日期及 Tenant。
- 支援申請人部門主管、父部門主管、下一層級主管、指定層級主管、主管鏈及根主管解析。
- 多人符合時依明確順序產生候選，不依資料庫未定義的自然順序。

### 8. 部門職務（`FM_PROG002D0006`）

- 維護部門內的業務職務，例如採購窗口、財務審核人或資安窗口。
- 一項職務可配置一或多位有效擔任人。
- 職務與職稱分離：職稱是頭銜，職務是流程需要尋找的業務責任。
- `ORG_DUTY` Resolver 可依部門與職務取得簽核人。
- 核決權限命中後也可將結果導向指定部門職務。

### 9. 簽核群組（`FM_PROG003D0001`）

- 建立 Tenant 內可重複引用的簽核群組，維護成員、順序、狀態及有效期間。
- `CANDIDATE`：成員成為同一 Task 候選人，其中一人處理即可。
- `ALL`：建立平行 Multi-instance，每位成員都必須完成自己的簽核。
- `SEQUENTIAL`：依群組成員順序逐一簽核。
- 流程發布時驗證 Assignment Rule 與群組 `ASSIGNMENT_MODE` 完全一致。
- 群組不存在、停用、無有效成員、設定格式錯誤或派送模式不一致時禁止發布。
- 群組可用於起單政策、Task Resolver、工作代理 scope 與核決權限結果。
- Runtime 保存實際解析成員快照，日後修改群組不會改寫歷史流程。

### 10. 工作代理（`FM_PROG003D0002`）

- 維護委託人、代理人、授權範圍、狀態及生效／失效時間。
- 支援全部工作 `ALL`、指定流程 `PROCESS`、指定簽核群組 `APPROVAL_GROUP` scope。
- 過期、未生效或停用授權不可使用。
- 工作代理與代起單授權分開，不能拿簽核代理權限冒用他人申請。
- `DELEGATE` 使用 Flowable delegation 保留原 Task owner，暫交代理人處理。
- `RESOLVE` 只允許目前代理人把工作交還原 owner。
- 手動委託中的 Task 不可直接核准、退回、駁回或補件重送。
- 請假代簽使用獨立的範圍代碼 LEAVE_ALL、LEAVE_PROCESS、LEAVE_APPROVAL_GROUP。代理人可直接依節點政策核決。原有授權仍只供手動委託使用，詳見 [請假代簽設定](backend/doc/42-請假代簽自簽政策規劃.md)。
- 委託與歸還皆保存 Task Action、表單快照與指派快照。

### 11. 流程設計與版本（`FM_PROG004D0001`）

- 建立流程主檔，維護流程代碼、名稱、狀態與目前版本。
- 建立及修改草稿版本；已發布版本不可直接改寫，變更必須建立新版本。
- 內嵌 BPMN Designer，支援一般 Start／End Event、User Task、受控 `DATA_ACTION`／`GROOVY` System Task、Sequence Flow，以及 Exclusive／Inclusive／Parallel Gateway。
- 全員與循序簽核透過 Task Policy 設定，發布時產生 Multi-instance 配置；不是直接編輯任意 BPMN Multi-instance XML。
- 保存 BPMN XML、版本號、內容 digest、發布者、發布時間及 Flowable deployment 關聯。
- 發布前驗證 BPMN 結構、表單綁定、Task Policy、Assignment Rule 與簽核群組設定。
- 發布時部署至 Flowable；Runtime 固定啟動明確的已發布版本。
- 設計器保存原始 BPMN，部署時才替 User Task 注入 FlowMint Assignment Listener。
- 已執行流程不會因 current version 改變而漂移至新流程定義。

#### 11.1 User Task Policy

- 逐節點設定派送方式：`ASSIGNEE`、`CANDIDATE`、`ALL`、`SEQUENTIAL`、`APPLICANT_CORRECTION`。
- 補件節點直接指派表單申請人，需綁定表單、設定可編輯欄位並安排重送後的出線。
- 設定是否允許退回、駁回、轉派及加簽。
- 意見必填使用節點級政策：`NEVER`、`ALWAYS`、`ON_REJECT_RETURN`；畫面未提供任意逐動作的獨立開關。各操作的必要理由仍依專用規則驗證。
- 循序與平行加簽可分別啟用；平行加簽單批上限為 1～20 人。
- 自我簽核政策：`ALLOW`、`SKIP_TO_NEXT`、`REQUIRE_ALTERNATE`、`INCIDENT`。
- 重複簽核人政策：`KEEP_EACH_LEVEL`、`MERGE_CONSECUTIVE`、`SKIP_ALREADY_APPROVED`。
- 設定節點表單欄位為 Hidden、Read 或 Edit。
- 設定 Task SLA 處理期限 1～8760 小時。
- 設定提前提醒小時數；必須大於等於 1 且小於處理期限。留空則只發送逾時通知。
- 未設定期限的節點不產生 due date，也不進入 SLA 通知掃描。

#### 11.2 Assignment Rule 與 Resolver

- 後端資料模型與 Runtime 支援多條有順序的 Assignment Rule；目前設計器屬性面板只編輯 `ruleSeq = 1`，尚未提供完整多規則編輯介面。
- 一般簽核節點需要有效 Assignment Rule；`APPLICANT_CORRECTION` 補件節點不需設定一般 Resolver。
- `FIXED_ACCOUNT`：固定帳號。
- `APPROVAL_GROUP`：簽核群組。
- `INITIATOR_ORG_HEAD`：申請人主要部門主管。
- `PARENT_ORG_HEAD`：申請人父部門主管。
- `NEXT_HIGHER_LEVEL_HEAD`：下一個更高簽核層級主管。
- `TARGET_LEVEL_HEAD`：指定簽核層級主管。
- `LEVEL_HEAD_CHAIN`：依簽核層級展開主管鏈。
- `ROOT_ORG_HEAD`：根組織主管。
- `DIRECT_MANAGER`：員工直屬主管。
- `MANAGER_CHAIN`：沿直屬主管關係展開主管鏈。
- `ORG_TITLE`：指定組織範圍與職稱的人員。
- `ORG_DUTY`：指定部門職務擔任人。
- `APPROVAL_AUTHORITY`：依表單內容匹配核決權限。
- `FORM_ACCOUNT_FIELD`：依表單人員欄位取得簽核帳號。
- `FORM_ACCOUNT_FIELD_MANAGER`：取得表單指定人員的直屬主管。
- `TARGET_LEVEL_HEAD` 支援 `EXACT`、`EXACT_OR_HIGHER`、`UP_TO_LEVEL`；逐級簽到指定層級通常搭配 `SEQUENTIAL`。
- Resolver 只回傳同 Tenant、員工與 membership 有效的登入帳號。
- Preview 使用與 Runtime 相同的 Resolver 核心，可輸入申請人、節點與測試表單 JSON。
- Preview 顯示實際候選帳號與解析路徑，供發布前檢查。
- Runtime 保存規則、Resolver 類型、候選帳號、部門、職稱、層級與解析時間快照。

#### 11.3 核決權限

- 直接內嵌於流程設計，用表單金額、分類或其他欄位決定簽核路徑與人員。
- 規則依設定順序執行，可組合多項欄位條件。
- 欄位目錄由已發布 Form.io Schema 遞迴取得，包含 Container、Columns、Table 等巢狀欄位。
- 命中後可導向簽核層級、職稱、職務、簽核群組或固定帳號。
- 支援候選去重、`MAX_RESULTS` 與 `STOP_AFTER_APPROVAL`。
- Preview 可帶入真實表單變數驗證金額或分類條件。

#### 11.4 起單政策與代起單

- 支援 `ALL`、`ACCOUNT`、`ORG_UNIT`、`APPROVAL_GROUP` 起單政策。
- 無政策、無命中允許規則或命中任一拒絕規則時，一律拒絕起單。
- 拒絕規則優先，避免寬鬆 `ALL` 規則蓋過特定禁止條件。
- 本人申請仍須通過 Tenant、員工、主要任職與起單政策。
- 實際登入發起人與申請人不同時，必須命中有效 `fm_process_start_proxy` 授權。
- 代起單授權可套用全部流程或指定流程，並檢查狀態及有效期間。
- 流程保存實際發起人，表單保存申請人；主管鏈永遠依申請人組織解析。

### 12. 表單設計與版本（`FM_PROG005D0001`）

- 建立表單主檔及多個版本，支援草稿、驗證、發布與建立下一版。
- 內嵌 Form.io Designer，支援文字、數字、日期、選項、Email、Container、Columns、Table、Data Grid／Edit Grid 等元件。
- 保存 Form.io Schema、UI Schema、客製 JavaScript、Data Action Binding、內容 digest 與發布資訊。
- 發布後版本不可直接改寫；Runtime 固定使用流程正式綁定的表單 ID 與版本號。
- 流程可把表單綁定在起單或指定 User Task。
- 節點欄位政策支援 Hidden、Read、Edit，後端也會重新檢查可寫欄位。
- Form.io 輸入元件 key 必須在同一表單版本內唯一，包含 Data Grid／Edit Grid 內的子欄位。
- 客製 JavaScript 的 `onFieldChange` 由單一 `ctx` 取得事件，欄位 key 位於 `ctx.changed?.component?.key`。
- 純日期欄位使用 Form.io `input` 搭配 `inputType = date`，產生瀏覽器原生 `<input type="date">`。

表單的 `applicantAccount` 和內部流程 API 的 `ownerAccount` 都指申請人。若 `abc` 代 `xxx` 發單，兩者都是 `xxx`，實際發單人 `initiatorAccount` 是 `abc`。表單設計請見[申請人與實際發單人](backend/doc/04-流程與表單規格.md#request-accounts)。

#### 12.1 Submission 驗證

- 送單前由後端依已發布 Form.io Schema 再驗證，不只依賴瀏覽器。
- 驗證 required、型別、長度、數值範圍、pattern、Email、multiple。
- 遞迴驗證 Container 及 DataGrid／EditGrid 每筆明細。
- Schema 或資料錯誤會在建立 form data 與啟動 Flowable 前拒絕。
- 表單必須確實綁定於該流程版本，不能拿任意已發布表單啟動其他流程。

#### 12.2 客製 JavaScript

- 表單版本可保存模組化 JavaScript。
- 支援 `onFormLoad`、`onFieldChange`、`beforeSubmit`、`afterSubmit` lifecycle。
- Context 提供表單取值／設值、Form.io component、訊息及受控 Data Action 呼叫。
- `beforeSubmit` 可執行業務驗證並阻止送單。
- Designer 提供 Script 編輯、驗證、Preview 與執行訊息。
- Runtime 載入發布版本 Script，不會跟隨草稿變動。

#### 12.3 Data Action Binding

- 視覺化設定表單欄位與已發布 Data Action 的 request／response mapping。
- 支援 `FORM_LOAD`、`FIELD_CHANGE`、`BUTTON_CLICK`、`BEFORE_SUBMIT`、`AFTER_SUBMIT`、`SELECT_OPTIONS` 情境。
- Request Mapping 從表單資料組合參數；Response Mapping 把結果回填表單欄位。
- Binding Editor 提供 Action 選擇、欄位 path、測試資料與 Preview。
- `BEFORE_SUBMIT` Action 失敗時可阻止正式送單。

### 13. DataSource Pool（`FM_PROG006D0001`）

- 依 Tenant 管理外部 JDBC 連線池。
- 維護 Pool ID、名稱、JDBC URL、Driver、帳號、加密密碼、狀態與連線參數。
- 支援建立、查詢、編輯、停用與連線測試。
- Data Action 只引用 Pool ID，瀏覽器及表單不取得連線密碼。
- Runtime 受控建立／重用資料來源，避免無限制開啟外部連線。
- 同一交易 Action 的所有 Step 必須使用同一 Pool；目前不宣稱支援跨資料庫原子交易。

### 14. Data Action（`FM_PROG006D0002`）

- 建立可由不同表單重複使用的參數化資料操作。
- `QUERY` 只允許查詢；`COMMAND` 執行異動；`TRANSACTION` 在同一 Pool 交易內執行多 Step，任一步失敗即回滾。
- Action 採草稿／發布版本，表單正式引用固定版本。
- SQL Step 依 execution order 執行，支援 `SELECT_ONE`、`SELECT_LIST`、`INSERT`、`UPDATE`、`DELETE`。
- 支援單次 `ONCE` 與陣列批次 `FOR_EACH` 執行。
- SQL 使用 Named Parameter，JSON 值只作 JDBC value binding，不用字串串接 SQL。
- 參數可來自 request body、server context、目前 item 與前置 Step 結果。
- 保留 `tenantId`、`loginAccount`、`businessKey`、`processInstanceId`、`now`，且不能由前端覆寫。
- 後續 Step 可引用前一步 rows、affected rows 或 generated key。
- Result Mode 支援 `OBJECT`、`LIST`、`AFFECTED_ROWS`、`GENERATED_KEY`、`NONE`。
- 單筆無資料回傳 `null`，清單無資料回傳空陣列。
- 支援預期異動筆數檢查，不符時可使整體交易回滾。
- Preview 顯示解析參數、逐 Step 結果、異動筆數、耗時與錯誤位置。
- Transaction Preview 可 rollback，避免試跑污染外部資料。
- 發布前驗證 SQL、Named Parameter、Step、Pool 與 mapping。
- 公用入口為 `POST /api/fm/data-actions/{actionCode}/execute`。
- Query SELECT Step 支援受控 transient retry；單一 `ONCE / SELECT_LIST` Query 另提供 NDJSON Streaming 端點。
- 執行稽核可記錄 Action／版本、表單、流程、事件、操作者、時間、筆數、狀態與 request／response digest。

### 15. Workspace（`/workspace`）

- 作為登入後摘要與導覽，整合我的待辦、最近申請、通知及統計，不在頁面內直接 render 正式表單。
- 顯示真實待辦、申請及未讀通知統計，不使用展示假資料。
- 提供「前往申請中心」入口；起單目錄及填單職責由 `/requests/start` 路由承擔。
- 提供「我的流程紀錄」快捷入口，導向一般使用者專用的 `/fm_prog007d0004`。
- Tenant 來自登入者 membership，不允許手寫其他 Tenant。
- 支援重新整理各區及由清單進入申請中心、Task、申請明細。
- 通知 API 支援單筆已讀及全部已讀；Workspace 目前只接入單筆已讀。

### 16. 正式起單

- `/requests/start` 依 Tenant 級 `fm_process_category` metadata 分類、排序並搜尋可發起流程；分類不是 Java／Vue 寫死常數。
- `/requests/start/[processDefId]` 是獨立填單頁，受控選擇本人或有效代理申請人，並管理 Form.io、Script、Data Action 與附件生命週期。
- Load 與 Submit 都重新檢查 Tenant membership、申請人在職、主要任職、起單政策及代起單。
- 只載入流程正式綁定的發布版 Form.io Schema、UI Schema、Script 與 Data Action Binding。
- 前端執行 Form.io、custom lifecycle 與必要 Data Action，後端仍會獨立重驗所有安全與資料規則。
- `submit` 必須提供 `Idempotency-Key`，防止連點及網路重送建立重複流程。
- 同 key、同內容重送回傳原結果；同 key、不同內容則拒絕。
- Tenant 內部 `businessKey` 不可重複；使用者可讀的 `documentNumber` 由 Tenant 單據規則產生，兩者分欄保存。
- 單據規則支援 Tenant 時區、年／月重設、受控格式 token 與交易內併發安全流水號；未配置單據類型的流程維持 UUID 識別。
- 同一交易建立 `SUBMITTED` 表單資料、啟動指定 Flowable definition、建立 `RUNNING` 流程索引、指派首關並寫入快照與 `SUBMIT` Action。
- 任一步失敗時 FlowMint 與 Flowable 一起回滾，不留下半完成流程。
- 不提供一般流程刪除 API；撤回、取消、駁回及終止都必須保留稽核。

### 17. 我的待辦與 Task 明細

- Inbox 只回傳登入者為 assignee 或 candidate 的有效 Task。
- Tenant 與登入帳號由 server context 決定，body 無法代查他人待辦。
- Task load 每次重新檢查 Task 狀態及操作者權限。
- 顯示 Form.io 表單、送單資料、節點政策、合法退回目標及歷次動作。
- 依欄位政策呈現 Hidden、Read、Edit。
- 顯示流程、申請人、節點、建立時間、due date、即將到期與逾時狀態。
- 顯示正式附件並提供具 Tenant／Task 權限檢查的下載；附件顯示物件不會被誤判為關卡欄位異動。
- 可開啟該實例的完整 BPMN 流程圖，已完成節點與目前節點分色標示，對話框可重複開關。
- 僅知道 Task ID 不足以操作，所有 action 都再次檢查 assignee／candidate／delegate 狀態。

### 18. 完整簽核動作

- `APPROVE`：檢查目前處理權與意見政策，保存快照和 Action 後完成 Task；末關完成時流程與表單轉 `COMPLETED`。
- `RETURN`：只在政策允許時使用；目標必須是同一發布版本中、不同於目前節點的 `APPLICANT_CORRECTION` 補件 User Task，不要求該節點曾經執行。表單轉 `RETURNED`，由申請人補件。
- `RESUBMIT`：只允許申請人補件 Task；更新可編輯欄位、重跑 Schema 驗證、建立新 revision／快照後繼續原流程。
- `REJECT`：依政策檢查原因，保存證據後終止 Flowable；流程與表單轉 `REJECTED`。
- `TRANSFER`：政策必須允許；目標限同 Tenant 有效員工，清除原候選、指定新 assignee 並保存新指派快照。
- `DELEGATE`：必須有有效工作代理授權，Flowable 保留原 owner。
- `RESOLVE`：只允許目前代理人完成代理並把 Task 還給 owner。
- `ADD_SIGN`：政策必須允許；原處理人選擇同 Tenant 有效員工執行循序前加簽。
- `complete-add-sign`：加簽人只能留意見並歸還原處理人，不能直接核決流程。
- 平行加簽：原簽核人發起多人徵詢，所有成員回覆前母任務等待；全部回覆後仍由原簽核人核決，一人不同意不會自動駁回流程。
- 所有動作都檢查目前狀態、Tenant、操作者與節點政策，並建立不可變表單快照及 Task Action。

### 19. 我的申請、撤回與取消

- 清單包含登入者本人申請及由登入者代他人發起的流程。
- 顯示業務單號、流程、申請人、實際發起人、狀態與目前節點。
- 只有表單 Owner 或實際發起人可查看明細。
- 明細提供完整 Action 時間軸、表單 revisions、快照內容、正式附件及下載。
- 預設摘要顯示目前等待關卡、指派類型與簽核人帳號／姓名；按「查看流程進度」才載入完整 BPMN 圖。
- 流程圖固定使用該實例實際發布版本，依 Flowable 歷程標示已完成及進行中節點；申請人、實際發起人、目前受派／候選人及已有動作紀錄的流程參與者可查看。
- `WITHDRAW`：只有表單 Owner 可撤回 `RUNNING` 流程，原因必填；流程與表單轉 `CANCELLED`。
- `CANCEL`：只有實際發起人可取消 `RUNNING` 流程，服務代申請情境；與申請人撤回分開稽核。
- 完成、駁回、撤回與取消會通知表單 Owner 及實際發起人，相同帳號自動去重。

### 19A. 我的流程紀錄（`FM_PROG007D0004`）

- 主要提供給 `COMMON01` 一般使用者，`BPM_ADMIN` 也可進入，但資料範圍不會因管理角色而擴張。
- 清單只納入登入者是表單申請人、流程實際發起人，或已有本人 Task Action 的流程；Tenant 與帳號固定由 Header 和 Security Context 決定，不能代查他人。
- 同一流程同時符合申請人、發起人與簽核人關係時只顯示一筆，並標示全部本人關係。
- 支援全部相關、我申請／發起的、我簽核的三種頁籤，以及流程狀態、本人處理結果、關鍵字、發起日期、處理日期與分頁查詢。
- 現行日期篩選由後端以伺服器預設時區換算日期邊界，頁面時間則依瀏覽器時區顯示；尚未統一成 Tenant 時區，跨時區情境須另外驗收。
- 詳情可查看唯讀表單、附件、簽核軌跡、歷次表單快照及 BPMN 進度；曾實際簽核者即使不是申請人或發起人，也必須在後端重新驗證參與關係後才能查看。
- 本程式與 Admin `/operations/processes` 流程監控分離，不提供全 Tenant 查詢、改派、Retry、終止流程、Incident 或其他管理操作。
- `FM_PROG007D0004Q` 負責清單查詢，`FM_PROG007D0004E` 負責詳情與流程圖權限；UI Menu 掛在 `FM_PROG007D`「我的工作」。

### 20. 不可變稽核與快照

- Task Action 類型包含 `SUBMIT`、`APPROVE`、`REJECT`、`RETURN`、`RESUBMIT`、`WITHDRAW`、`CANCEL`、`TRANSFER`、`DELEGATE`、`RESOLVE`、`ADD_SIGN`、`ADD_SIGN_COMPLETE`、平行加簽的 `PARALLEL_ADD_SIGN_*`、`ADMIN_REASSIGN` 與 `TERMINATE`。現行沒有獨立的 `COMMENT` Action；意見附在對應動作紀錄。
- Action 保存 Tenant、流程、Task、節點、操作者、申請人、意見、時間及快照關聯。
- `fm_form_snapshot` 保存當時表單版本、revision、JSON 與 SHA-256 digest。
- `fm_task_assignment_snapshot` 保存 Resolver 類型、規則路徑、候選帳號、組織、職稱、層級與解析時間。
- 退回後重新進入同一 BPMN 節點會建立新的 resolution sequence，不覆蓋舊指派。
- 快照及 Action 不提供一般 update／delete API，防止事後竄改。
- Task、申請明細與營運監控共用同一稽核來源。

### 21. 異常處理（`/operations/incidents`）

- Resolver 找不到簽核人時保留未指派 Task 並建立 `OPEN` Incident，不讓異常證據隨回滾消失。
- Incident 保存 Tenant、流程、Task、Task Definition Key、錯誤碼、訊息與解析 context；Task category 保存 Incident ID。
- 可依 `OPEN`、`RESOLVED`、`IGNORED` 篩選並查看處理人、時間、理由與 context。
- 僅系統管理員或 `FLOWMINT_OPERATIONS` 可使用。
- Retry：依原流程版本、原節點和啟用規則重新解析；成功後恢復指派、保存快照並關閉 Incident，失敗則整筆回滾且保持 `OPEN`。
- Reassign：選項只列同 Tenant 有效員工；要求理由、精確 Incident／Task 關聯及執行中流程，成功後建立 `ADMIN_REASSIGN` 稽核。
- Terminate：只處理 `RUNNING` 流程且理由必填；先建立 `TERMINATE` 快照／Action，再終止 Flowable，流程轉 `TERMINATED`、表單轉 `CANCELLED`，其餘 `OPEN` Incident 轉 `IGNORED`。
- 使用條件式狀態更新，防止兩位管理者重複處理同一異常。
- Groovy System Task 失敗時保存執行紀錄、受控錯誤、安全輸入／輸出摘要及處理歷程，並以 Tenant 與操作權限隔離。
- Groovy Retry 以原始輸入重新執行；Recalculate 則以最新表單資料重新計算 mapping 後執行。失敗嘗試不會被覆蓋，處理結果保留稽核軌跡。
- 外部 HTTP 結果若因斷線或 timeout 無法確認，不應盲目 Retry；腳本應使用冪等 request ID，或先向外部系統查詢原請求狀態。
- Data Action System Task 目前沒有同等的專屬 Retry／Recalculate Incident 操作畫面。

### 22. 站內通知中心

- 每個 Tenant 與帳號有獨立 `IN_APP` 收件匣、最近通知及未讀數。
- 支援重新整理、單筆已讀與全部已讀；更新同時限制 Tenant、登入帳號、通知 ID 與 channel。
- `TASK_ASSIGNED`：新待辦指派。
- `PROCESS_COMPLETED`：流程完成。
- `PROCESS_REJECTED`：流程駁回。
- `PROCESS_CANCELLED`：撤回或取消。
- `TASK_DUE_SOON`：即將到期。
- `TASK_OVERDUE`：已逾時。
- Task 通知送給目前 assignee／candidate；流程狀態通知送給 Owner 與 Starter。
- 以 Tenant、事件類型、reference、收件帳號產生穩定事件 ID，再以資料庫 `NOT EXISTS` 去重。
- Listener 重入、Incident Retry 或排程重掃不會重複建立相同通知。

### 23. Email 與通知範本

- 郵件先寫入 Outbox，再由排程寄送及重試。多個實例同時掃描時會略過其他實例正在寄送的郵件。若 SMTP 已接受郵件，但服務在保存成功狀態前中斷，恢復後仍可能重寄。
- 收件地址取同 Tenant、啟用且有效的員工 Email；沒有 Email 時保留站內通知且不阻斷流程。
- 每封信建立 `EMAIL/PENDING` notification delivery record。
- `PROVIDER_MESSAGE_ID` 精確保存 郵件 `MAIL_ID`。
- `FmNotificationDeliverySyncJob` 每三分鐘把 `SUCCESS_FLAG=Y` 的信件同步為 `SENT` 並保存成功時間。
- FlowMint 提供 app 層 `SendMailHelperJob` 相容替代版本；寄送失敗會更新 notification 的重試次數、下次重試時間與受控錯誤，第三次失敗後轉為 `FAILED` 並停止重送。
- 使用 通知範本管理／FreeMarker 範本：`FMTASKASG`、`FMPROCMP`、`FMPROREJ`、`FMPROCAN`、`FMTASKDUE`、`FMTASKOVD`。
- 站內與 Email 共用相同範本語意；範本缺失或 render 失敗時使用內建安全 fallback，不讓文案錯誤阻斷流程。

### 24. Task SLA 排程

- Task 建立時依發布版 Policy 設定 Flowable due date。
- `FmTaskDeadlineNotificationJob` 每五分鐘分頁掃描有效且有 due date 的 Task。
- 進入提醒區間產生 `TASK_DUE_SOON`，超過期限產生 `TASK_OVERDUE`。
- 排程在發出提醒前重新確認待辦狀態及期限。已指派的待辦只通知目前處理人，未指派時通知候選人。已結案或延期至提醒區間外的待辦會略過。
- 沿用站內通知、Email Outbox、範本及穩定 ID；相同 Task／事件／收件人只發一次。
- 目前採 elapsed hours，不扣除週末、假日或非工作時間。

### 25. 流程監控（`/operations/processes`）

- 只允許系統管理員或 `FLOWMINT_OPERATIONS`，並固定限制 header Tenant。
- 支援 `RUNNING`、`COMPLETED`、`REJECTED`、`CANCELLED`、`TERMINATED` 狀態。
- 可搜尋流程編號、business key、流程名稱、申請人及實際發起人。
- `%`、`_` wildcard 會 escape，避免改變查詢語意。
- 採 10／30／50／100 筆後端分頁，count／page 條件下推 MyBatis。
- 清單顯示流程版本、Owner、Starter、目前 User Task、起訖時間、總耗時、最近期限與逾時數。
- 明細顯示時間排序的 Task Action、表單 revision、內容 digest 與當時 JSON。
- 流程、Action、Snapshot 都以 Tenant 加 Process Instance ID 雙重限制。
- 正常 active Task 可由具管理員改派權限的人員預覽並改派，保存理由、指派／表單快照、Action 與通知；不必先製造 Incident。
- 可查看平行加簽批次，並對符合條件的未回覆成員執行管理員改派。
- 終止仍走有理由、有狀態檢查及稽核的受控 API。

### 26. 營運報表（`/operations/reports`）

- 僅系統管理員或 `FLOWMINT_OPERATIONS` 可用；日期格式 `yyyy-MM-dd`，預設 30 天，最多 366 天。
- 摘要顯示流程總數、各狀態數、完成平均耗時、逾時 Task、未來 24 小時到期 Task。
- 每日趨勢顯示起單量、完成量、當日完成平均耗時；無資料日期補零。
- 流程定義 Top 20 顯示起單量、完成量、完成率及平均耗時。
- 完成率以區間起單 cohort 的目前完成狀態計算，執行中流程自然反映在比率。
- 節點效能 Top 20 顯示完成樣本、平均與最長處理時間。
- 節點時間由最早 Assignment Snapshot 到 `APPROVE`、`REJECT`、`RETURN` 或 `RESUBMIT` 完成 Action 計算。
- `TRANSFER`、`DELEGATE`、`ADD_SIGN` 等非完成動作不被誤算為 Task 完成；現行沒有獨立的 `COMMENT` Action。
- 指標以聚合 SQL／Flowable count 計算，不先把大量明細載入 JVM。

### 27. 狀態、併發與安全

- 表單狀態：`DRAFT`、`SUBMITTED`、`RETURNED`、`COMPLETED`、`REJECTED`、`CANCELLED`。
- 流程狀態：`RUNNING`、`COMPLETED`、`REJECTED`、`CANCELLED`、`TERMINATED`、`SUSPENDED`。
- 主檔狀態：`DRAFT`、`PUBLISHED`、`INACTIVE`；版本狀態：`DRAFT`、`PUBLISHED`、`RETIRED`。
- Resolver 狀態：`RESOLVED`、`INCIDENT`、`SUPERSEDED`；Incident 狀態：`OPEN`、`RESOLVED`、`IGNORED`。
- 狀態轉換由後端 Logic／Domain 控制，前端不能直接提交任意終態。
- 高風險管理操作要求 reason，並以目前狀態條件更新避免重複處理。
- 起單使用 idempotency key；重要主檔與組織搬移使用 lock／expected version。
- 動態 SQL 的值使用 JDBC parameter，不允許把表單值拼成 SQL 結構。
- DataSource 密碼及不必要敏感欄位不回傳給表單或一般前端頁。
- 完成、駁回、取消、終止後不可再執行一般 Task action。

### 28. 可配置的業務應用

不修改 FlowMint 核心程式，即可利用表單、BPMN、Resolver、核決條件與 Data Action 配置：

- 請購、採購及付款簽核。
- 費用報銷、預支與預算申請。
- 請假、加班、出差與人事異動。
- 合約、用印、法務及資訊安全審查。
- 帳號權限、設備領用與系統變更申請。
- 客戶、供應商或其他主檔資料變更流程。
- 其他可由 Form.io 表單及 BPMN 簽核路徑表達的企業流程。

每個正式業務應用通常需要配置表單版本、流程版本、節點政策、Assignment Rule、起單政策、表單綁定、通知範本及 Program／角色權限。

### 29. AI Provider 與簽核解說（`FM_PROG010D0001`）

- 管理 Tenant-scoped OpenAI、Gemini、Groq 與 OpenRouter Provider，API Key 以 AES-GCM 加密保存。
- 正式待辦只在合法處理人主動操作時送出受控 Context，不會自動呼叫外部 AI。
- 分析結果包含摘要、風險、問題與參考建議，不修改表單或代替使用者核准。
- Content Hash、Generation、快取、Token 用量、耗時與 append-only access ledger 提供重現與稽核依據。
- 第一版不解析附件；真實 Provider Key、正式網路與多帳號 E2E 尚待完成。

### 30. 外部系統 API（`FM_PROG010D0002`／`FM_PROG010D0003`）

- FJ02 提供 API Client 查詢、新增、編輯、停用、Key 簽發／輪替／撤銷及高風險操作稽核。
- Key 認證同時檢查 Tenant、Client 狀態、Scope、IP、有效期限與配額，不接受外部呼叫者覆寫安全 Context。
- 外部發單以 Idempotency Key、Request Ledger 與既有 Runtime 起單核心避免重複流程及繞過表單／起單政策。
- 提供流程狀態查詢與受控 Form／Process／組織人員唯讀 API。
- FJ03 使用獨立 Program 權限顯示 Springdoc OpenAPI 說明，不從 Client 管理頁洩漏未授權契約。
- 程式、MariaDB Schema、Program 與管理 UI 已完成；正式外部 Client、流量與跨 Tenant E2E 尚待驗收。

### 31. System Task：Data Action 與 Groovy

- BPMN Designer 提供兩種受控 System Task：`DATA_ACTION` 與 `GROOVY`；發布後都轉為平台固定 Delegate，不允許任意指定 Java class 或 expression。
- Data Action 固定選取同 Tenant、有效且已發布的 Action 版本，支援 `QUERY`、`COMMAND`、`TRANSACTION`。Request Mapping 可使用 `FORM_DATA.path`、受控 `PROCESS_CONTEXT.name` 與 `CONSTANT:value`；Response Mapping 只可寫回合法的 `FORM_DATA.path`。
- Groovy 設定 input／output schema、request／response mapping、timeout 與腳本。Designer 可先 CHECK 語法與契約，再以 Preview 試跑；發布時重新編譯並固定版本、script hash 與 manifest，Runtime 不採用之後被修改的草稿內容。
- Groovy 在 FlowMint 主 JVM 的受控執行器內非同步執行，不需要獨立 worker。可使用 Java 21 `HttpClient` 與 `groovy-json` 呼叫 API 及處理 JSON；必須自行檢查 timeout、非 2xx、回應格式、敏感資訊與冪等性。
- Groovy 未設定 Response Mapping 時不會為了空輸出無意義地改寫表單；有 mapping 時才依契約驗證並寫回表單／流程 context。
- Groovy 執行失敗會建立 Incident，可在營運 UI 查看歷程，使用原始輸入 Retry 或最新表單資料 Recalculate。外部系統結果不確定時，應先查詢外部狀態，不可直接重送非冪等操作。
- 不開放原生任意 BPMN Script Task、任意 Java class、expression、直接 SQL 或獨立任意 HTTP 節點。資料庫整合使用 Data Action；HTTP 邏輯由受控 Groovy 腳本處理。
- Groovy 核心路徑已完成 Flowable／MariaDB E2E；尚需完整多帳號瀏覽器、正式權限與部署環境回歸。Data Action 尚需 `QUERY`／`COMMAND` 真實全流程、跨資料庫、實際資料量及專屬 Incident 維運驗收。

## 文件索引

核心文件位於 `backend/doc`：

- [使用 Codex 建立表單、流程與 Data Action](backend/doc/39-使用Codex建立表單流程與資料動作.md)

- [新系統總綱](backend/doc/00-新系統總綱.md)
- [核心資料模型](backend/doc/01-核心資料模型.md)
- [組織與簽核人規格](backend/doc/03-組織與簽核人規格.md)
- [流程與表單規格](backend/doc/04-流程與表單規格.md)
- [安全權限與稽核](backend/doc/05-安全權限與稽核.md)
- [後端程式規範](backend/doc/06-後端程式規範.md)
- [API 規格](backend/doc/08-API規格.md)
- [程式編排](backend/doc/09-程式編排.md)
- [開發路線](backend/doc/12-開發路線.md)
- [資料庫規範](backend/doc/13-資料庫規範.md)
- [前端實作規範](backend/doc/15-QIFU4前端實作規範.md)
- [後端持久層規範](backend/doc/16-QIFU4後端持久層規範.md)
- [開發進度](backend/doc/18-開發進度.md)
- [原始碼排版與交付規範](backend/doc/19-原始碼排版與交付規範.md)
- [動態資料服務規格](backend/doc/20-動態資料服務規格.md)
- [MariaDB 操作規範](backend/doc/21-MariaDB操作規範.md)
- [附件上傳與儲存規格](backend/doc/22-附件上傳與儲存規格.md)
- [請購單流程與表單配置規格](backend/doc/23-請購單流程與表單配置規格.md)
- [共用單據編號規格](backend/doc/24-共用單據編號規格.md)
- [Workspace 與申請中心重構規劃](backend/doc/25-Workspace與申請中心重構規劃.md)
- [平行加簽規劃](backend/doc/26-平行加簽規劃.md)
- [正式會簽配置與實作指南](backend/doc/27-正式會簽配置與實作指南.md)
- [流程簽核改派規劃](backend/doc/28-流程簽核改派規劃.md)
- [AI 簽核解說精靈規劃](backend/doc/29-AI簽核解說精靈規劃.md)
- [採購單與驗收單表單流程配置規劃](backend/doc/30-採購單與驗收單表單流程配置規劃.md)
- [公司名片申請單表單流程配置規劃](backend/doc/31-公司名片申請單表單流程配置規劃.md)
- [外部系統 API 管理與流程拋單規劃](backend/doc/32-外部系統API管理與流程拋單規劃.md)
- [System Task 與 Data Action Task 規劃](backend/doc/33-SystemTask與DataActionTask規劃.md)
- [BPMN 流程設計操作說明](backend/doc/34-BPMN流程設計操作說明.md)
- [System Task Groovy 腳本規劃](backend/doc/35-SystemTask的Groovy腳本規劃.md)
- [組織人員資料檢查規劃](backend/doc/36-組織人員資料檢查規劃.md)
- [部門人員與主管配置操作說明](backend/doc/37-部門人員與主管配置操作說明.md)
- [表單 Custom JavaScript 規劃說明](backend/doc/FM_PROG005D0001_cust_js規劃說明.md)
- [Data Action 使用說明](backend/doc/使用FM_PROG006D0002說明.md)
- [系統內建說明與操作指南索引](backend/doc/43-系統內建說明與操作指南索引.md)
