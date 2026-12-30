# FlowMint 操作手冊

[FlowMint 首頁](README.md) · [操作手冊](README-usage.md) · [功能參考](README-features.md) · [安裝與部署](README-setup.md)

[請假申請範例](#leave-example) · [程式入口總表](#程式入口總表) · [常見問題排除](#常見問題排除)

## 使用 FlowMint

想直接用自然語言建立簽核應用？參考 [Codex 操作教學](backend/doc/39-使用Codex建立表單流程與資料動作.md)，從描述需求、建立測試庫草稿、Playwright 驗收，到產生供 IT 匯入的 SQL 套件。

FlowMint 將一個可執行的簽核應用拆成「組織與人員」、「表單」、「簽核流程」及「執行權限」四部分。建議依下列順序初始化；前一步尚未完成時，不要先發布後面的流程：

```text
建立 Tenant 與使用者 membership
  → 建立員工、任職、部門與主管關係
  → 執行組織人員資料檢查並修正問題
  → 建立簽核群組及核決規則
  → 設計、驗證並發布 Form
  → 設計 BPMN
  → 為每個 User Task 綁定 Published Form 與 Task Policy
  → 為一般簽核節點設定 Assignment Rule；補件節點直接指派申請人
  → 視需要設定 Data Action 或 Groovy System Task
  → 簽核人解析預覽（Resolver Preview）與發布檢查
  → 發布 BPMN Process
  → 到申請中心測試起單、簽核、退回及流程進度
```

### 1. 初始化一個租戶專案

FlowMint 以 Tenant 隔離資料。一個新 Tenant 至少需要完成以下設定，才具備可起單及可指派的基本條件：

1. 建立 Tenant，並將管理者與測試帳號加入該 Tenant 的 membership。
2. 建立組織版本、根部門及下層部門，設定組織層級。
3. 建立員工與任職資料；每位申請人應有一筆有效的主要任職。
4. 設定部門主管、直屬主管、職稱或部門職務。流程若使用主管解析規則（Resolver），對應關係不可缺少或形成循環。
5. 完成人員與組織設定後，開啟「組織人員資料檢查（`FM_PROG002D0007Q`）」，檢查部門主管、員工直屬主管、組織樹及工作代理四個區塊；依畫面的問題說明與處理建議，回到對應的維護程式修正資料，再重新執行檢查。
6. 建立流程會使用的簽核群組，設定模式、成員、順序及有效期間。
7. 配置流程的起單政策，以及使用者需要的程式與角色權限。

登入帳號需啟用、加入對應 Tenant，並取得操作所需的程式與角色權限。

<a id="form-preview"></a>

### 2. 設計與發布 Form

表單設計入口為「Form 表單設計（`FM_PROG005D0001`）」。建立表單主檔時先決定穩定且不可任意變更的 Form Code，例如 `LEAVE_REQUEST`；系統會建立可編輯的 Draft 版本。

**Form.io 表單設計器**　從左側工具箱拖入文字、日期或下拉選單等元件，在右側畫布排列申請欄位，再切換至「試跑」檢查填單效果。

[![Form.io 表單設計器的草稿示範，左側為元件工具箱，右側為公司名片申請單畫布](backend/doc/pic/form-preview.png)](backend/doc/pic/form-preview.png)

1. 可先點選 Designer 上方的「操作指南」，依元件配置、欄位 Key、Preview、Custom JavaScript、Data Action Binding 與發布順序逐步操作，再使用 Form.io Designer 放入文字、數字、日期、選項、Email、Container、Columns、Table、Data Grid／Edit Grid、附件等元件。
2. 為每個輸入元件設定唯一的 `key`。BPMN Gateway、核決規則、Data Action 與 Custom JavaScript 都以 key 讀取欄位，不要以顯示名稱作為程式契約。
3. 設定 required、型別、長度、數值範圍、格式與明細欄位驗證。送單時後端會依同一份 Published Schema 再驗證。
4. 如需查詢選項或回填外部資料，先發布 DataSource Pool／Data Action，再於表單建立 Binding；資料庫密碼及任意 SQL 不會下放瀏覽器。
5. 如需欄位連動或送單前檢查，可加入表單級 Custom JavaScript，並在 Designer 內完成格式檢查與 Preview。
6. 使用 Preview 測試初始載入、欄位變更、明細增刪、Data Action、附件與送單驗證。
7. 驗證通過後發布 Form。Published 版本不可直接修改；後續調整應建立下一個 Draft 版本。

Custom JavaScript 支援 `onFormLoad`、`onFieldChange`、`beforeSubmit`、`afterSubmit` 等 lifecycle。`beforeSubmit` 會在 Designer「驗證送出」、正式起單、`APPROVE` 與 `RESUBMIT` 前執行，不會在 `REJECT`／`RETURN` 執行；`afterSubmit` 只會在正式後端 API 成功後執行，Designer Preview 不會執行。唯讀畫面不觸發 `onFieldChange`。Script 適合處理介面連動及補充驗證，但關鍵權限、金額與資料完整性仍由後端驗證，不能只依賴瀏覽器 Script。

<a id="business-card-flow"></a>

### 3. 設計與發布 BPMN 流程

流程設計入口為「BPMN 流程設計（`FM_PROG004D0001`）」。建立流程主檔時設定穩定的 Process Key，例如 `LEAVE_APPROVAL`，再於 Draft 版本使用內嵌 bpmn-js Designer 編輯流程。

**BPMN 流程設計器**　在畫布選取「部門主管審核」，右側就會顯示節點屬性、綁定表單與欄位權限。主管核准後，首次申請會進入行政審查與校稿，原樣補印且無例外時則可直接進入印製授權。

[![BPMN 流程設計器的草稿示範，畫布選取部門主管審核節點，右側顯示 UserTask 屬性](backend/doc/pic/business-card-flow.png)](backend/doc/pic/business-card-flow.png)

1. 建立一個 Start Event、所需的 User Task／Gateway，以及可到達的 End Event。
2. 每個 User Task 使用穩定且唯一的 Task Definition Key；版本升級時若節點業務意義相同，應保留相同 key。
3. 點選 User Task，在同一個節點屬性面板選擇一張同 Tenant、已發布的 Form Version。每個 User Task 只能綁定一張表單。
4. 設定 Task Policy，包括派送方式、駁回、退回、轉派、循序／平行加簽開關、意見必填政策，以及 SLA、提醒、自簽與重複簽核政策。代理操作另依有效工作代理授權判斷。
5. 設定 Assignment Rule，例如申請人部門主管、直屬主管、上層主管、簽核群組、組織職稱、核決權限或固定帳號。
6. 設定該節點的表單欄位權限：`HIDDEN`、`READ` 或 `EDIT`。申請內容通常唯讀，只有補件節點開放必要欄位修改。
7. 同一流程版本中，每張 User Task 綁定的表單都必須包含 Gateway 條件引用的所有欄位 key。即使表單只在分流後使用，缺少任一 key 也會阻擋發布。請為可能無法命中的分支設定 default flow。
8. 如需資料整合，加入 System Task 並選擇 `DATA_ACTION`，固定綁定已發布的 Data Action 版本及 request／response mapping。
9. 如需受控程式邏輯，選擇 `GROOVY`，設定 input／output schema、mapping、timeout 與腳本；先執行 CHECK，再用 Preview 驗證。外部 HTTP 呼叫必須自行處理 timeout、非 2xx、回應格式及冪等性。
10. 使用簽核人解析預覽（Resolver Preview）帶入實際申請人與測試表單資料，確認解析出的簽核帳號、順序與略過原因。
11. 執行發布檢查。所有 User Task 都必須具有有效 Form Binding 與 Task Policy；一般簽核節點另需 Assignment Rule，`APPLICANT_CORRECTION` 補件節點直接指派申請人；System Task 的版本、契約、mapping 與腳本也必須通過驗證。
12. 發布流程。FlowMint 會在部署版本中為 User Task 注入 Assignment Listener，並把 System Task 轉為固定後端 Delegate 後部署至 Flowable；設計器保存的原始 BPMN 不需要手工加入 listener。

發布順序一定是 **Form 先、BPMN 後**。流程綁定的是明確的 Published Form Version，不會自動跟隨表單的最新草稿。表單建立新版本後，必須建立流程新 Draft、重新選擇該 Form Version、完成 Preview 與發布檢查，再發布新的 Process Version。既有流程實例仍使用啟動當時的版本，不會中途漂移。

設計時可點選右側屬性面板的「配置說明」，查閱依操作順序編排的 14 個主題，內容涵蓋流程骨架、節點、連線、Gateway、表單綁定、Task Policy、簽核人規則、補件、Data Action 與 Groovy System Task。說明視窗支援搜尋，並依目前選取的節點開啟相關主題。

<a id="requisition-items"></a>

### 4. 起單與簽核

**填寫請購明細**　輸入數量和單價後，表單會自動計算各列金額。下圖兩筆品項的未稅金額分別為 600 元和 350 元，按 5% 計稅後合計 997.50 元。

[![請購單中影印紙與資料夾的數量、單價、未稅小計、稅額及含稅總額](backend/doc/pic/requisition-items.png)](backend/doc/pic/requisition-items.png)

1. 登入後由 `/workspace` 查看待辦、最近申請與通知摘要。
2. 前往 `/requests/start` 申請中心，依分類或搜尋選擇可發起的流程。
3. 在 `/requests/start/[processDefId]` 填寫正式表單、執行表單 Script／Data Action、上傳附件並送出。
4. 簽核人在 `/tasks/[taskId]` 查看流程指定的表單版本與欄位權限，依 Task Policy 執行核准、駁回、退回、轉派、代理或加簽。
5. 申請人可在 `/requests/[processInstanceId]` 查看單據狀態、目前關卡、目前簽核人、表單快照、附件及 BPMN 流程進度。

<a id="approval-tour"></a>

**主管審核請購單**　左側顯示申請人的需求、用途與預算資料。主管可以在右側選擇核准、退回或駁回，填寫簽核意見後再確認送出。

[![部門主管查看資訊部辦公用品請購單，選取核准並填寫意見](backend/doc/pic/task-approval.png)](backend/doc/pic/task-approval.png)

**查看流程進度**　同一張單完成主管簽核和總務審查後，流程圖以綠色標出已完成節點，藍色標出目前的「採購部商務審查」。上方工具列可縮放流程圖。

[![執行中的請購流程，主管與總務已完成，採購部商務審查進行中](backend/doc/pic/process-progress.png)](backend/doc/pic/process-progress.png)

遇到找不到簽核人、組織資料失效或解析設定錯誤時，FlowMint 會建立 Assignment Incident，不會默默略過必要簽核。Groovy System Task 執行失敗也會建立可追蹤的執行 Incident。營運人員可由 `/operations/incidents` 查看安全摘要與歷程，依異常類型執行 Retry、Reassign、Terminate，或以原始輸入 Retry／最新表單資料 Recalculate，並在 `/operations/processes` 與 `/operations/reports` 追蹤流程及統計。

### 5. 版本與發布原則

- Draft 可反覆編輯、驗證及 Preview；Published 內容不可直接改寫。
- Form 與 BPMN Process 各自管理版本；相同的 `v1` 只代表各自主檔的第一個正式版本。
- BPMN 的每個 User Task 固定綁定一個已發布 Form Version。
- 發布 BPMN 時才產生 Flowable deployment，並將 FlowMint Assignment Listener 注入部署內容。
- 新版本只影響之後建立的流程實例；執行中的實例繼續使用原本的 BPMN、Form 與指派快照。
- 正式上線前至少測試正常核准、條件分流、金額邊界、退回補件、駁回、附件權限、找不到簽核人與跨 Tenant 存取。

## 程式操作手冊

### 程式入口總表

選單依程式設定與角色權限顯示；若看不到所需功能，請管理員確認程式註冊、角色授權及租戶成員資格。

| 程式／頁面 | 用途 | 建議使用時機 |
|---|---|---|
| `FM_PROG001D0001` | Tenant 與 membership | 建立租戶、加入或停用租戶帳號 |
| `FM_PROG002D0001` | 員工與任職 | 建立員工、主要任職及直屬主管 |
| `FM_PROG002D0002` | 部門與組織樹 | 建立部門階層、檢視組織樹 |
| `FM_PROG002D0003` | 組織簽核層級 | 定義課、部、處等由低至高的核決層級 |
| `FM_PROG002D0004` | 組織職稱 | 建立職稱並連結簽核層級 |
| `FM_PROG002D0005` | 部門主管 | 指定主要主管、副主管及代理主管 |
| `FM_PROG002D0006` | 部門職務 | 定義特定部門職務及擔任人 |
| `FM_PROG002D0007Q` | 組織人員資料檢查 | 檢查部門主管、直屬主管、組織樹及工作代理資料 |
| `FM_PROG003D0001` | 簽核群組 | 建立財務、法務、資訊等可重用簽核群組 |
| `FM_PROG003D0002` | 工作代理 | 設定期間代理與代理範圍 |
| `FM_PROG004D0001` | BPMN 流程設計 | 設計、驗證、Preview 及發布流程 |
| `FM_PROG005D0001` | Form 表單設計 | 設計、試跑及發布 Form.io 表單 |
| `FM_PROG006D0001` | DataSource Pool | 建立供 Data Action 使用的外部資料庫連線 |
| `FM_PROG006D0002` | Data Action | 建立受控查詢或異動，供表單欄位使用 |
| `FM_PROG010D0001` | AI Provider | 設定簽核解說使用的 AI 供應商與模型 |
| `FM_PROG010D0002` | 外部 API Client | 建立外部系統 Client、Key、Scope、配額及 IP 白名單 |
| `FM_PROG010D0003` | 外部 API 說明 | 查看外部發單及流程查詢 API 的使用方式 |
| `/workspace` | 工作台 | 查看待辦、最近申請與通知摘要 |
| `/requests/start` | 申請中心 | 搜尋流程並開始填單 |
| `/tasks/[taskId]` | 待辦處理 | 核准、駁回、退回、轉派、代理或加簽 |
| `/requests/[processInstanceId]` | 申請詳情 | 查看表單、附件、簽核軌跡與 BPMN 進度 |
| `/fm_prog007d0004` | 我的流程紀錄 | 一般使用者查詢自己申請、發起或實際簽核過的流程 |
| `/operations/incidents` | 指派與 Groovy 執行異常 | 處理找不到簽核人、Groovy 執行失敗及其重試／重算 |
| `/operations/processes` | 流程監控 | 查詢執行中及已完成流程 |
| `/operations/reports` | 營運報表 | 查看流程數量、處理時間與逾期待辦 |

### 共通操作方式

- 清單頁先輸入查詢條件，再按「查詢」；「清除」只重設條件，不會刪除資料。
- 「新增」會進入建立頁；清單中的「編輯」會載入該筆資料及其明細。
- 建立成功後，Tenant、Form Code、Process Key、Action Code 等穩定識別通常不可修改；名稱及說明才是顯示用途。
- `ACTIVE` 代表可供 Runtime 使用；停用只阻止之後的新使用情境，不應破壞既有流程稽核資料。
- 有生效與失效時間的設定，以 Runtime 執行當下是否落在有效期間判定。
- 刪除或停用前先確認沒有流程、任職、群組或版本仍在引用；畫面若拒絕操作，應先解除相依關係。
- 表單、流程及 Data Action 採版本發布制；「儲存草稿」與「發布」是不同動作。

### Tenant 與帳號：`FM_PROG001D0001`

1. 在清單以 Tenant 代碼或名稱查詢；按「新增」建立 Tenant。
2. 填寫 Tenant ID、Tenant 代碼、名稱、預設語系、預設時區、狀態與說明後儲存。Tenant ID／代碼建立後視為穩定識別。
3. 進入編輯頁，在 membership 區輸入既有登入帳號；若勾選建立新帳號，另填初始密碼與確認密碼。
4. 設定生效時間及是否為該帳號的預設 Tenant，再按加入。
5. membership 清單可重設密碼、停用或重新啟用。停用 membership 不等於刪除登入帳號。
6. 使用該帳號重新登入，確認能取得正確 Tenant，且不能存取其他 Tenant 的資料。

### 員工、部門與組織

#### 員工與任職：`FM_PROG002D0001`

1. 以員工編號、帳號或姓名查詢，按「新增」。
2. 選擇 Tenant，填寫員工編號、登入帳號、顯示名稱、Email、手機、語系、時區、狀態與有效期間。
3. 儲存員工後，在任職區選擇部門、職稱及直屬主管來源。
4. 若主管來源為「指定員工任職（`EXPLICIT`）」，選擇「指定直屬主管」；若由組織規則解析，確認部門主管資料已建立。
5. 設定主要任職、狀態與有效期間後儲存。每位申請人在同一時間應只有一筆主要任職。
6. 兼任可新增其他任職，但流程的申請人部門及主管鏈預設以主要任職解析。

<a id="org-tour"></a>

#### 部門與組織樹：`FM_PROG002D0002`

展開組織樹即可查看部門的上下層關係。每列顯示部門代碼、名稱、類型及版本，可直接進入編輯。

[![組織樹展開公司、部門與下屬單位，各列提供編輯入口](backend/doc/pic/organization-tree.png)](backend/doc/pic/organization-tree.png)

1. 先建立根部門，再建立下層部門；填寫部門代碼、名稱、簡稱、父部門、類型、排序、虛擬部門、狀態與有效期間。
2. 一般部門選擇 `DEPARTMENT`；純分類或矩陣組織才使用 `VIRTUAL`，避免讓虛擬節點誤入主管鏈。
3. 使用「組織樹」選擇 Tenant 並載入樹狀結構；必要時勾選包含停用資料。
4. 調整父部門前先確認不會形成循環；儲存時帶入畫面取得的版本，避免覆蓋其他管理者的異動。

#### 簽核層級、職稱、主管與職務

1. 在「組織簽核層級（`FM_PROG002D0003`）」建立層級方案，設定方案代碼、名稱、是否預設、狀態與有效期間；於層級明細由低至高加入層級及排序。
2. 在「組織職稱（`FM_PROG002D0004`）」建立職稱，選擇其簽核層級（Level），設定是否為主管職稱、排序及有效期間。
3. 在「部門主管與代理主管（`FM_PROG002D0005`）」選擇部門與主管員工，設定主管類型、優先序及有效期間。正式主要主管使用 `HEAD`；副主管及代理主管依實際職責使用對應類型。
4. 在「部門職務（`FM_PROG002D0006`）」選擇部門，建立職務代碼、名稱、用途及有效期間，再於擔任人區加入員工並指定主要擔任人。
5. 完成後使用 BPMN 的「簽核人解析預覽（Resolver Preview）」分別測試申請人部門主管（`INITIATOR_ORG_HEAD`）、直屬主管（`DIRECT_MANAGER`）、組織職稱（`ORG_TITLE`）或部門職務（`ORG_DUTY`），不要只確認主檔已儲存。

完整配置順序、最高部門、最高負責人、主要／兼任任職及同一人管理多個部門的範例，請參閱 [部門人員與主管配置操作說明](backend/doc/37-部門人員與主管配置操作說明.md)。完成後進入「組織人員資料檢查（`FM_PROG002D0007Q`）」執行即時檢查；頁面固定顯示部門主管、員工直屬主管、上級部門與組織樹、工作代理四個區塊，並提供問題影響、判定依據、處理建議及維護入口。檢查頁不會自動修改正式資料。

### 簽核群組：`FM_PROG003D0001`

1. 建立群組代碼、名稱、處理方式、狀態與說明。
2. `CANDIDATE` 表示任一有效候選人可處理；`ALL` 表示群組內每位有效成員都必須完成；`SEQUENTIAL` 依優先序逐一處理。
3. 儲存主檔後，在成員區選擇員工、設定優先序、狀態及有效期間。
4. 編輯或刪除成員後重新執行簽核人解析預覽（Resolver Preview），確認實際帳號與順序。
5. BPMN User Task 的派送方式必須與群組處理方式相容，否則發布檢查會拒絕。

### 工作代理：`FM_PROG003D0002`

1. 選擇 Tenant、被代理人及代理人。
2. 選擇代理範圍：全部工作、指定流程或指定簽核群組；後兩者需再選對應識別碼。
3. 設定是否允許再次轉代理、狀態、開始時間、結束時間及原因後儲存。
4. 代理必須已生效且雙方帳號有效。工作代理只影響待辦處理，不授權代理人代替委託人發起申請。
5. 選「工作委託」時，由原處理人手動委託，代理人回覆後交還本人核決。
6. 選「請假代簽」時，授權生效期間新建的符合範圍待辦直接派給代理人，沿用原簽核人的層級、額度及節點政策。既有待辦不變，到期也不收回已派出的待辦。
7. 新建請假代簽預設勾選「禁止代理人簽核本人申請的表單」。取消勾選後，只有節點允許自簽才可代簽本人申請。代起單以表單申請人判斷。若代理人受限，待辦轉為指派異常，請由管理員處理。

舊授權保留原節點政策。詳見[設定與驗收說明](backend/doc/42-請假代簽自簽政策規劃.md)。

### Form 完整操作：`FM_PROG005D0001`

1. 進入 Designer 後可先按「操作指南」，依內建教學確認元件、欄位 Key、Preview、Custom JavaScript、Data Action Binding 與發布方式；再於清單按「新增」，選擇 Tenant，輸入不可重複的表單代碼、表單名稱、狀態與說明，儲存後系統自動建立 Version 1 Draft。
2. 進入編輯頁並選擇 Draft 版本。從左側工具箱拖曳元件到畫布，點選元件設定 Label、Key、預設值、驗證與顯示規則。
3. 可使用「加入單據編號」建立平台管理的唯讀 `documentNumber`，或使用「加入申請人欄位」加入 Runtime Context 欄位；不要另寫 Script 偽造這些系統資料。
4. 附件元件設定允許類型、單檔大小、檔案數量與總容量。Preview 不會真的上傳附件，正式附件需到申請頁驗證。
5. Custom JavaScript 應保持可讀格式，使用 lifecycle 與「系統 API 說明」列出的 `ctx` API，不直接存取密碼或資料庫。需要內部 API 時使用平台共用 Axios 與既有授權，不在 Script 內嵌 token、密鑰或任意外部網址。
6. 若使用 Data Action Binding，選擇已發布 Action、事件、request mapping 及 response mapping；先在 Action Preview 驗證，再測試表單 Preview。
7. 按「儲存草稿」保存 Designer、Schema、Script 與 Binding；再以 Preview 輸入資料並按「驗證送出」。
8. 修正所有 required、型別、元件 key、Script 及 Binding 錯誤後按「發布草稿」。發布後該版本只可檢視。
9. 需要修改時按「建立新版本」，由最新版複製成 Draft；修改、Preview、發布後，再到 BPMN 新版本重新綁定。

### BPMN 完整操作：`FM_PROG004D0001`

1. 在清單按「新增」，選擇 Tenant，輸入流程代碼、名稱、分類、分類內排序、狀態與說明；儲存後系統建立 Version 1 Draft。
2. 若沒有合適分類，可在分類管理輸入分類代碼、顯示名稱、Bootstrap Icon 與排序後儲存。申請中心會使用此 metadata 顯示流程。
3. 在畫布建立單一 Process，以及可完整連通的 Start Event、User Task、Gateway、Sequence Flow 與 End Event。
4. 點選 User Task，確認節點代碼與名稱，再選擇「顯示表單」。清單只會列出同 Tenant 的 Published Form。
5. 設定派送方式、自簽政策、重複簽核政策、意見必填、處理期限、提前提醒，以及允許的退回、駁回、轉派、代理和加簽動作。
6. 設定解析方式及其必要參數：固定帳號、簽核群組、目標層級、職稱、職務或表單人員帳號欄位等。
7. 設定欄位權限。原始申請資料通常採 `READ`，簽核專用欄位採 `EDIT`，內部或不適用欄位採 `HIDDEN`。
8. 對 Exclusive／Inclusive Gateway 設定條件及 default flow；不得在 Parallel Gateway outgoing flow 上設定不會生效的條件。
9. 需要 System Task 時選擇 `DATA_ACTION` 或 `GROOVY`。Data Action 固定綁定 Published Action；Groovy 設定契約、mapping、timeout 與腳本，先執行 CHECK，再以 Preview 驗證輸入、輸出與錯誤處理。
10. 按「儲存草稿」。簽核人解析預覽（Resolver Preview）使用已儲存規則，因此修改節點後要先儲存，再輸入測試表單 JSON 執行預覽。
11. 分別以一般申請人、兼任人員、簽核人本人及邊界金額測試解析結果；System Task 另測試成功、timeout、格式錯誤及外部服務失敗情境。
12. 按「發布草稿」。後端會驗證 BPMN、Process Key、每個 User Task 的 Form Binding／Policy、一般簽核節點的 Assignment Rule、Gateway 條件、Resolver，以及 System Task 的固定版本、契約、mapping 與腳本，成功後才部署至 Flowable。
13. 已發布版本只能檢視；修改流程時使用「建立新版本」，重新確認所有節點設定後再發布。

### DataSource Pool 與 Data Action

#### DataSource Pool：`FM_PROG006D0001`

1. 選擇 Tenant，填寫連線池代碼、名稱、資料庫類型、JDBC URL、帳號、密碼及連線池參數。
2. 驗證 SQL 應使用該資料庫安全且低成本的查詢，例如 `SELECT 1`。
3. 按「測試連線」，確認畫面回傳資料庫產品、版本及耗時後再儲存並啟用。
4. 編輯時密碼留空表示沿用現有密碼；輸入新密碼會取代原設定。
5. 正被 Published Data Action 使用的連線池不要任意停用。

<a id="action-tour"></a>

#### Data Action：`FM_PROG006D0002`

以取得部門組織路徑的 `FM_GET_ORG_PATH` 為例，設計者在 SQL Steps 設定具名參數查詢、結果欄位及回傳格式，讓表單能使用查詢結果。

[![Data Action 設計器中的組織路徑查詢，包含 SQL、Result Key 與逾時設定](backend/doc/pic/data-action.png)](backend/doc/pic/data-action.png)

1. 建立或編輯時可先按 Data Action 卡片標題右側的「操作指南」，查閱 Action Type、Mapping、SQL Step、批次、條件、Preview、發布與安全限制；再選擇 Tenant 與 DataSource Pool，設定 Action Code、名稱、類型、Request Schema、每分鐘呼叫上限與說明。
2. 依執行順序新增 Step，設定 Step Code、Statement、Execution Mode、SQL、Result Key、Result Mode、逾時及最大回傳筆數。
3. SQL 使用 Named Parameter；值由 Request、Server Context、目前 item 或前一步結果綁定，不以字串拼接使用者輸入。
4. 批次處理選擇 `FOR_EACH` 並設定 Array Path；有條件執行時設定 Continue Condition。
5. 先儲存草稿，再輸入測試 JSON 執行 Preview。Preview 預設 Rollback；確認每一步參數、結果與異動筆數。
6. 驗證預期異動筆數、錯誤回滾及空結果後發布版本。Form Binding 只能正式引用 Published Action。
7. 由 Execution Audits 查看執行狀態、耗時與 digest；稽核資料不應保存明文密碼或敏感內容。

### AI Provider：`FM_PROG010D0001`

1. 選擇 Tenant，輸入 Provider 代碼、顯示名稱及 Provider 類型。
2. 填寫 Base URL、Model ID、API Key、Temperature、最大輸出 Token 與逾時秒數。
3. 同一 Tenant 可指定一個預設 Provider；啟用前先執行連線測試。
4. 編輯時 API Key 留空表示不變；輸入新值會立即取代舊 Key，且無法由畫面讀回。
5. Provider 停用或測試失敗時，Task AI 解說不可假裝成功，應查看錯誤訊息及稽核紀錄。

### 外部 API Client：`FM_PROG010D0002`、`FM_PROG010D0003`

1. 建立 Client Code、名稱、系統類型、每分鐘上限、每日配額、狀態與說明。
2. 只勾選必要 Scope，並限制允許的流程、Initiator 帳號與 IP Allowlist。
3. 產生或輪替 API Key 後立即複製並交由外部系統安全保存；明文 Key 關閉視窗後不再顯示。
4. 外部系統依「外部 API 說明（`FM_PROG010D0003`）」顯示的契約傳送 Tenant、Client、API Key、Idempotency Key 與 request body。
5. 重送同一業務請求必須沿用 Idempotency Key；不要以重建 Key 或改變 business key 規避重複送單保護。
6. 上線前測試有效請求、Scope 不足、IP 不符、配額超限、重複請求及流程狀態查詢。

<a id="leave-example"></a>

### 從零建立第一支流程：請假申請範例

以下範例只示範操作順序，實際欄位與核決規則仍依公司制度設定：

1. 在「Tenant 與帳號範圍（`FM_PROG001D0001`）」建立 Tenant，加入申請人、主管及管理者帳號。
2. 在「部門與組織樹（`FM_PROG002D0002`）」建立公司根部門與申請人部門。
3. 在「員工與任職（`FM_PROG002D0001`）」建立申請人與主管，配置有效主要任職。
4. 在「部門主管與代理主管（`FM_PROG002D0005`）」將主管設為申請人部門的正式主要主管（`HEAD`）。
5. 在「Form 表單設計（`FM_PROG005D0001`）」建立 `LEAVE_REQUEST`，加入假別、開始日期、結束日期、天數及原因，完成預覽（Preview）後發布 Form v1。
6. 在「BPMN 流程設計（`FM_PROG004D0001`）」建立 `LEAVE_APPROVAL`：Start → `managerApproval` → End。
7. 選取 `managerApproval`，綁定 `LEAVE_REQUEST v1`，設定原申請欄位唯讀、簽核意見可編輯，簽核人解析方式選擇「申請人部門主管（`INITIATOR_ORG_HEAD`）」。
8. 儲存流程後，以申請人帳號執行簽核人解析預覽（Resolver Preview）；確認解析結果是預期主管，再發布 Process v1。
9. 以申請人登入 `/requests/start` 起單；以主管登入 `/tasks/[taskId]` 核准。
10. 回到 `/requests/[processInstanceId]` 確認狀態為完成，並檢查表單快照、簽核動作及 BPMN 進度。

### 常見問題排除

| 狀況 | 優先檢查 |
|---|---|
| 選單看不到程式 | 程式是否註冊、Role 是否授權、帳號是否有有效 Tenant membership |
| 申請中心看不到流程 | Process 是否 Active 且 Published、分類是否有效、起單政策是否允許目前帳號 |
| BPMN 選不到表單 | Form 是否屬於同一 Tenant 且已發布；Draft 不會出現在清單 |
| 流程發布顯示 User Task 設定不完整 | 該節點是否同時具備 Form Binding、Task Policy 與至少一條 Assignment Rule |
| 簽核人解析預覽找不到人 | 員工、Tenant 成員資格、主要任職、主管／群組成員及有效期間是否完整 |
| Gateway 沒有走預期分支 | 條件使用的欄位 key、型別與測試 JSON 是否一致，是否有 default flow |
| Form Preview 可過但正式送單失敗 | 後端會重新驗證 Schema、欄位權限、Script、Data Action 與附件；依畫面錯誤逐項修正 |
| Published 版本無法編輯 | 這是不可變版本設計；建立新 Draft 版本後修改 |
| Data Action Preview 失敗 | Pool 連線、Named Parameter、Request Schema、Step 順序、逾時與預期異動筆數 |
| 待辦沒有指派給任何人 | 到 `/operations/incidents` 查看解析路徑與失敗原因，修正組織或規則後再處理 Incident |
| 修改 Form 後流程仍顯示舊欄位 | 流程固定綁定明確 Form Version；建立流程新版本並重新綁定後發布 |

## 重要頁面

| 路徑 | 功能 |
|---|---|
| `/login` | 登入 |
| `/workspace` | 工作台、申請、待辦與通知中心 |
| `/requests/start` | 依分類瀏覽、搜尋可發起流程及選擇本人／代申請情境 |
| `/requests/start/[processDefId]` | 獨立正式填單、附件上傳與送出 |
| `/requests/[processInstanceId]` | 申請詳情、目前簽核人、附件、歷程與 BPMN 進度 |
| `/tasks/[taskId]` | 待辦表單、附件、流程進度與簽核動作 |
| `/operations/incidents` | 指派與 Groovy System Task 執行異常處理 |
| `/operations/processes` | 流程實例監控與稽核明細 |
| `/operations/reports` | 流程營運報表 |
| `#/fm_prog002d0007` | 組織人員資料檢查 |
| `#/fm_prog010d0001` | AI Provider 管理 |
| `#/fm_prog010d0002` | 外部系統 API Client、Key、Scope 與配額管理 |
| `#/fm_prog010d0003` | 外部系統 API 說明 |

其他主檔與設計器頁面可由系統選單進入。
