# FlowMint Web Form 與 BPMN 設計器補測及驗收

2026-12-27｜本機 A01｜[返回 BUG 主清單](BUG_AUDIT_NEW.md)

**目前進度**　原定 8 項延伸測試已完成。本輪已測 13／13 項，Web Form 6／6、BPMN 7／7。已知例外及實測限制見文末。

**本輪結案**　NEW-051～056 已修正。NEW-007～009、057、058 已於補驗時修正。

## Web Form Design（FM_PROG005D0001）

| 編號 | 驗收內容 | 目前狀態 |
|---|---|---|
| WF-01 | 盤點可用元件，核對拖拉、複製、刪除、儲存及重載 | 通過，34／34，見 NEW-051～053 |
| WF-02 | 檢查必填、唯讀、隱藏、預設值與條件顯示 | 基本情境通過，見 NEW-053、054 |
| WF-03 | 驗證 Container、Columns、DataGrid、EditGrid 支援的巢狀配置與資料保存 | 三種配置通過，附件沿用 NEW-044、046 回歸 |
| WF-04 | 驗證 Data Action Binding 的設定、執行、欄位回填與失敗提示 | 通過，NEW-009 修正後已驗證回填失敗及重試 |
| WF-05 | 檢查欄位 Key 重複、改名或刪除後，相依設定是否仍有效或有提示 | 通過，NEW-055 已修正 |
| WF-06 | 比對同版本設計器預覽與正式填單的顯示、預設值和驗證結果 | 通過，兩筆 v1 實單與送單快照一致 |

## BPMN Flow Design（FM_PROG004D0001）

| 編號 | 驗收內容 | 目前狀態 |
|---|---|---|
| BP-01 | 盤點支援節點，核對建立、修改、刪除及重載 | 通過，7 種節點配置實測，Groovy 沿用既有紀錄 |
| BP-02 | 比對節點屬性面板設定、儲存內容及重開後的值 | 通過，核對使用者任務政策、連線條件及 Data Action 映射 |
| BP-03 | 核對節點綁定的表單版本及各欄位讀寫權限 | 通過，設計器換綁及兩關實單驗證，補件沿用 NEW-049 |
| BP-04 | 比對簽核人解析規則、候選人預覽與實際派送 | 14 種實派一致，職務正例已補驗（NEW-057），核決權限列 BP-05 |
| BP-05 | 核對核決權限、指定層級與逐級簽核的發布檢查及派送順序 | 8 個金額預覽與請購實派均通過，直接指定層級及三關實派已測，NEW-007、008 已修正並通過補驗 |
| BP-06 | 驗證 Data Action System Task 的版本綁定、請求與回應映射、發布及執行 | A01 兩筆實單回填正確，兩項發布攔截及 4 項自動測試通過 |
| BP-07 | 檢查不合法流程、缺少連線或必要設定時的發布攔截及提示 | 9 種異常均攔截，Chrome 提示已核對，修正後可發布，提示定位見 NEW-056 |

## 2026-12-27　WF-01 元件盤點

本機 A01 Chrome 操作實際設計器。逐一拖入元件、填入必要設定、複製貼上、刪除副本、儲存草稿、重載確認。修正前側欄 33 項，補回 File 後 34 項。各輪通過的元件去重後與最終側欄清單一致。

| 群組 | 數量 | 元件 type |
|---|---:|---|
| 基本元件 | 9 | textfield、textarea、number、password、checkbox、selectboxes、select、radio、button |
| 進階元件 | 12 | email、url、phoneNumber、tags、address、datetime、day、time、currency、file、survey、signature |
| 資料與 API | 5 | hidden、container、datamap、datagrid、editgrid |
| 版面配置 | 8 | htmlelement、content、columns、fieldset、panel、table、tabs、well |

主要測試表單代碼前綴為 QA_WF01_，通過批次為 1798355397096、1798355420305、1798355539084、1798355557347、1798355843047。最後一批 Address、File、Tabs、Well 重載後再次儲存，型別與 key 一致。Address 使用本機 Custom Provider 設定，未查詢外部地址。本項只驗收草稿操作，不含正式發布、實際上傳或每種屬性組合。

問題詳見 [NEW-051～053](BUG_AUDIT_NEW.md#web-form-與-bpmn-設計器專項檢查)。後端 Fm*Test 715 項、前端 69 項及前端正式建置通過。MariaDB 確認本輪 12 筆測試主檔均停用。

## 2026-12-27　WF-02 欄位屬性與手動地址

A01 Chrome 設計器試跑及正式填單均確認必填空白時顯示錯誤、唯讀欄位不可輸入、隱藏欄位不可見、預設值正確。切換 toggle 可顯示及隱藏 detail。可見時空白阻擋送單，隱藏時送單成功。MariaDB 保留唯讀及靜態隱藏欄位預設值。此處測試畫面行為，未驗證 API 欄位授權。

| 情境 | 流程實例 ID | MariaDB 核對 |
|---|---|---|
| 顯示並填妥必填欄位 | ff7c0780-01c5-11f2-a66b-902e16ae3e2d | toggle=yes，detail=QA |
| when/eq 條件隱藏 | 624be583-01c6-11f2-9ed3-902e16ae3e2d | toggle=no，無 detail |
| 單一 isEqual 條件隱藏 | 78639070-01c6-11f2-9ed3-902e16ae3e2d | toggle=no，無 detail |
| Address 切換手動輸入 | 87e6832d-01c6-11f2-9ed3-902e16ae3e2d | manual、QA Road、QA City |

未測複合條件、非文字條件來源及外部地址查詢。後端 716 項、前端 69 項與正式建置通過。四張測試單已撤回，七筆表單主檔均已停用。

## 2026-12-27　WF-03 巢狀元件與明細保存

本機 A01，透過 API 建立測試草稿，再由 Chrome 設計器儲存、重載及試跑。外層 Container（profile）內含 Columns（city、dept）、DataGrid（items）及 EditGrid（notes）。試跑與正式填單均各新增三列、刪除中間列並修改末列。下表記錄兩種明細列內的配置。

| DataGrid | EditGrid | 流程實例 ID | 最終狀態 |
|---|---|---|---|
| 直接放欄位 | 直接放欄位 | 179f92cf-01c7-11f2-aefa-902e16ae3e2d | 核對後撤回 |
| Container | Columns | 2d46f0a1-01c7-11f2-aefa-902e16ae3e2d | 核准結案 |
| Columns | Container | 43e816cf-01c7-11f2-aefa-902e16ae3e2d | 核准結案 |

送單、申請詳情及 MariaDB 均保留 SKU0、SKU2，數量 2、9，備註 N0、N2edit，費用 1、6.5。Container 保留 line 物件，Columns 未增加資料層級。後兩筆簽核 API 資料與申請詳情一致。第三筆另核對簽核畫面，EditGrid 摘要顯示備註，費用因 tableView=false 未列出。三筆皆無待辦，測試主檔已停用。本輪未發現新缺陷。

<a id="wf-04-data-action-binding"></a>

## 2026-12-27　WF-04 Data Action Binding

A01 Chrome 設計器以按鈕事件 lookupOrg 綁定唯讀查詢 FM_GET_ORG_PATH v1，儲存並重開草稿。設計器自動配對 submission.orgUnitId → orgUnitId，手動設定 orgPath.unitCode → codeOut、狀態 stateOut、錯誤 errorOut。試跑與正式填單均核對請求參數、版本及畫面值。

| 情境 | 試跑與正式填單結果 |
|---|---|
| 兩個有效組織 ID | 依次回填 00001、00002，保留前導零，狀態 SUCCESS |
| 查詢失敗 | 測試端單次將版本請求標頭改為不存在的 999999，API 回傳「找不到 Data Action Version」。畫面及 errorOut 顯示錯誤，狀態 ERROR，保留舊值 00001。恢復 v1 重查後清除錯誤並更新代碼 |
| 查詢成功但缺少回填值 | 清空組織 ID 後查詢回應成功，狀態仍為 RUNNING，保留舊值 00001，errorOut 為空。重現 NEW-009，暫緩修正。改用有效 ID 後可恢復 |

兩筆均在恢復成功後才送單。MariaDB 表單與 SUBMIT 快照均保存 00002。流程實例 a67b139c-01c7-11f2-91b9-902e16ae3e2d、b8411894-01c7-11f2-91b9-902e16ae3e2d 已撤回，兩組測試主檔均停用。未修改原 Data Action。

### 2026-12-28　WF-04 回填失敗與重試

A01 Chrome 以 QA_WF04_1798441728896 重測設計器試跑與正式填單。清空組織 ID 後，查詢成功但缺少 orgPath.unitCode，兩處均保留 00001，狀態轉為 ERROR，畫面和 errorOut 顯示缺少的路徑。有效 ID 重試後回填 00002、狀態 SUCCESS 並清除錯誤。另驗證不存在的版本仍回報查詢失敗，恢復 v1 可重查。未送單，流程及表單已停用。前端 70 項測試與建置通過。

## 2026-12-27　WF-05 欄位 Key 與相依設定

A01 草稿 API 拒絕重複 Key、改名後失效的 requestMapping、刪除 responseMapping、statusTarget 或 errorTarget 指向的欄位，以及移除綁定的按鈕事件。各次失敗後均能沿用原版本雜湊繼續編輯。

另發現 NEW-055，修正後舊版 when 與新版 conditions 的失效引用都會阻擋發布。Chrome 刪除來源欄位後看得到錯誤提示，草稿仍可重載。修正引用後透過 API 發布成功。後端 Fm*Test 共 717 項通過，三筆測試表單已停用。未執行 Data Action 查詢，NEW-009 另見 WF-04 補驗。

## 2026-12-27　WF-06 預覽與正式填單一致性

本機 A01 Chrome，兩份測試表單各自比對同一 v1 的草稿試跑、發布後唯讀預覽與正式填單。預設品號 QA12、數量 0、未勾選、中文多行內容、唯讀及隱藏狀態一致。已發布預覽禁止編輯，文字區塊保留換行。試跑修改未帶入正式填單。

試跑與正式頁分別輸入短品號 a 及數量 -1、格式不符的 abcd 及數量 11。兩處均顯示對應的最短長度、格式與上下限錯誤，未發出送單請求。改成合法值後可送出。條件顯示、巢狀資料及 Data Action 另見 WF-02 至 WF-04。

| 流程實例 ID | 正式送單結果 |
|---|---|
| a3c9f2af-01eb-11f2-9a08-902e16ae3e2d | 修改品號為 ZZ99、數量上限 10、勾選 true、備註甲與乙分兩行 |
| b43c7590-01eb-11f2-9a08-902e16ae3e2d | 保留預設品號 QA12、數量下限 0、未勾選 false、原始兩行備註 |

兩筆申請詳情、MariaDB 表單資料及 SUBMIT 快照均與送出內容相符。驗證後撤回，剩餘待辦為 0，測試主檔已停用。本項未發現新缺陷。Web Form 本輪到此結束，保留 WF-04 已知例外。

## 2026-12-27　BP-01 節點與草稿重載

本機 A01 Chrome 操作 bpmn-js 工具列與替換選單，對照 FmBpmnDesignValidator 允許的 XML 元件。後端接受 7 種流程節點型別，其中 serviceTask 分 Data Action 與 Groovy 兩種配置。Sequence Flow 為連線，另核對連通性。

| 節點 | 操作與結果 |
|---|---|
| Start Event、End Event | 刪除預設起訖，重新拖入、改名、連線。儲存重載後兩個新 ID 及名稱均保留 |
| User Task | 在連線上插入一般 Task，從替換選單轉為 User Task |
| Exclusive、Inclusive、Parallel Gateway | 拖入排他閘道，另兩種分別透過替換選單建立 |
| Data Action Task | 拖入專用節點，選取 FM_GET_ORG_PATH，XML 保存 DATA_ACTION、代碼及版本 1。未執行查詢，正式執行另見 BP-06 |
| Groovy System Task | 確認本機有專用入口。沿用 NEW-039、047 的編輯、重載及發布證據，本輪未重測拖入或刪除 |

QA_BP01_1798372390231 依序測試 User Task、三種閘道與 Data Action Task。每次改名、儲存、重載後核對 ID 與名稱，再刪除及儲存重載，均回到起訖兩節點與單一連線。MariaDB 草稿版本鎖為 10，無殘留活動或閘道。QA_BP01_1798372428193 保留新起訖標籤 QA begin、QA finish。

**工具列限制**　一般 Task 是轉型用的中間步驟。QA_BP01_1798372458878 未轉型直接儲存時收到「流程設計不允許 BPMN 元件：task」，重載仍是原草稿，版本鎖為 0。選單另列出複雜及事件型閘道等後端未開放的元件，未計入支援範圍。本輪 5 筆測試流程均未發布、已停用。未發現新的資料保存缺陷。

## 2026-12-27　BP-02 節點屬性面板

A01 Chrome 操作面板後儲存草稿、重載並查核 MariaDB。沿用 BP-01 節點名稱及版本證據。

| 測試流程 | 驗收結果 |
|---|---|
| QA_BP02_1798372575161 | FM_GET_ORG_PATH v1 請求 orgUnitId ← FORM_DATA.orgId、回應 orgPath.unitCode → FORM_DATA.unitCode。XML 與重開面板一致，未執行查詢 |
| QA_BP02_1798372618548 | finance 設為候選人承接、自簽需替代人、略過已簽核者、每次意見必填。關閉駁回，開啟退回、轉派、循序及平行加簽，平行上限 7 人，期限 36 小時、提前 4 小時提醒。12 項設定均保留，manager 和 review 維持原值 |
| 同上 | high 線條名稱改為 QA high，金額門檻從 100 改為 125。XML 及重開面板均為 amount >= 125，fallback 仍為預設路徑 |
| QA_BP02_1798372672757 | 期限縮至 1 小時後自動清除並停用提前提醒。再清空期限、關閉平行加簽，重載及查庫確認兩個時數均為 NULL，平行加簽為 N |

三筆流程均維持草稿並已停用。本輪未發現新缺陷。此項只驗證設定保存，實際派送、欄位權限及 Data Action 執行另依後續清單驗收。

## 2026-12-27　BP-03 表單版本綁定與欄位讀寫權限

- **設計器草稿**　QA_BP03_1798372884573。Chrome 將 finance 改綁另一張表單的 v2，勾選起單表單，設定 amount 可編輯、total 隱藏、onlyV2 為 NONE。重載及 MariaDB 的 fm_task_form_rule 均確認 finance 僅一筆 v2、startForm=true，manager 與 review 仍各一筆原表單 v1，預設唯讀。此換綁案例未發布。
- **兩關實單**　QA_BP03_1798372814048，流程實例 158b6341-01ed-11f2-b6a8-902e16ae3e2d。v1 起單後發布表單 v2，兩關均載入原表單 v1。第一關僅 noteA 可編輯，第二關僅 noteB 可編輯；internalMemo 由隱藏改為唯讀，noAccess 兩關均為 NONE。兩關各測四次受保護欄位變更，API 全部拒絕。Chrome 正常核准後，送單及兩次核准快照的資料版次依序為 1、2、3，僅指定欄位更新。流程 COMPLETED，無剩餘待辦。
- **適用範圍**　HIDDEN 與 NONE 在畫面隱藏並停用，待辦 API 仍包含欄位值，不能用於機密資料遮蔽。此行為符合[設計器操作指南](frontend-v-nx/pages/fm_prog004d0001/components/bpmnDesignerGuide.ts#L85)。本輪未發現新缺陷，測試主檔已停用。

## BP-04　候選人預覽與實際派送（2026-12-27）

A01 由 tester 在 Chrome 預覽 QA_BP04_1798373100435，發布後以相同表單資料送件。13 個平行節點各用一種規則，允許自簽並保留各層重複人選。畫面、API、Flowable 待辦及指派快照帳號均一致，13 筆快照皆為 RESOLVED。

| 派送 | 規則 | 帳號 |
|---|---|---|
| 指派 | DIRECT_MANAGER、INITIATOR_ORG_HEAD、NEXT_HIGHER_LEVEL_HEAD、FIXED_ACCOUNT、TARGET_LEVEL_HEAD（EXACT L5）、FORM_ACCOUNT_FIELD | fm00830 |
| 指派 | PARENT_ORG_HEAD、FORM_ACCOUNT_FIELD_MANAGER | fm00800 |
| 指派 | ROOT_ORG_HEAD | fm00002 |
| 候選 | ORG_TITLE | fm00830 |
| 候選 | APPROVAL_GROUP（PURCHASE_PROCESS_REVIEW） | fm00320、fm00320e01 |
| 候選 | MANAGER_CHAIN、LEVEL_HEAD_CHAIN | 快照依序為 fm00830 → fm00800 → fm00100 → fm00002 |

候選待辦比對帳號集合，逐級簽核順序及 APPROVAL_AUTHORITY 留給 BP-05。流程實例 `bffa860e-01ed-11f2-8d05-902e16ae3e2d` 已撤回，確認 CANCELLED、待辦 0 筆，三份測試流程定義均已停用。

A01 無有效職務及員工職務資料。ORG_DUTY 使用不存在的 QA_NO_DUTY，預覽回傳 NOT_FOUND，另一節點主管可解析時仍正確阻擋發布。未實派有效職務，改以 FmManagerSourceResolverTest 驗證同單位入選、跨單位排除及重複帳號去重。本次後端定向回歸 21 項全通過，未發現新缺陷。

### 2026-12-28　BP-04 職務候選人實派補驗

修正 NEW-057 後，在 A01 建立限時職務 QA_BP04_1798440693661，指派同部門 fm00830。tester 在 Chrome 預覽並以相同資料送件。ORG_DUTY 的唯一候選人為 fm00830，DIRECT_MANAGER 直接指派 fm00830。兩者畫面、API、Flowable 待辦及 RESOLVED 快照一致。

流程實例 20ed78a0-028b-11f2-8aab-902e16ae3e2d 已撤回，確認 CANCELLED、待辦 0 筆。流程、表單、員工職務及職務均已停用。FmManagerSourceResolverTest 共 8 項通過。

## BP-05　核決門檻與逐級簽核（2026-12-27）

- A01 tester 用已發布請購 v1 的 resolver-preview 核對 amountApproval。49,999 元為 fm00830，50,000、99,999 元加上 fm00800，100,000、199,999、200,000、299,999 元再加 fm00100，300,000 元再加 fm00002。只預覽核決權限，未送出正式請購單。
- 獨立測試流程以 TARGET_LEVEL_HEAD 指向請購第 3 條規則的層級。EXACT 查無人選，EXACT_OR_HIGHER 找到 fm00100。UP_TO_LEVEL 搭配 ASSIGNEE 時發布被擋，改用 SEQUENTIAL 可發布。
- 實例 f32c2f9c-01ee-11f2-bd21-902e16ae3e2d 依序由 fm00830 → fm00800 → fm00100 核准。每關以三個帳號查收件匣，僅當關一筆。末關完成後資料庫確認 COMPLETED。另三筆腳本中斷的實例均已撤回，四筆均無待辦，測試主檔已停用。
- 未發現新缺陷。NEW-007、008 當日暫緩，後續見特殊核決配置補驗。

### 2026-12-28　BP-05 請購 v1 實單補驗

本機 A01 的 tester 以資訊部主要任職送出 QA_BP05_1798441457676 系列測試單。幣別 TWD、稅率 0%，各單均標明請勿採購。透過 Chrome 登入各帳號，以 API 核對預覽、收件匣、待辦詳情及核准結果，再比對指派快照與簽核歷程。

八單均依序由 fm00830、fm00820、fm00610、fm00710 核准。金額核決均跳過已簽的 fm00830。下表單號前綴為 PR-A01-202612，箭頭表示實際收到待辦的順序。

| 單號尾碼 | 金額（元，依單號順序） | 金額核決待辦 |
|---|---|---|
| 000018 | 49,999 | 無，財務核准後自動結案 |
| 000011、000012 | 50,000、99,999 | fm00800 |
| 000013～000016 | 100,000、199,999、200,000、299,999 | fm00800 → fm00100 |
| 000017 | 300,000 | fm00800 → fm00100 → fm00002 |

000011～000017 驗證至最後一人能開啟待辦後撤回，未執行末關核准。試跑單 000010 因腳本讀取流程 ID 的欄位路徑錯誤，首關核准前已撤回。流程與表單狀態一致，000010～000017 為 CANCELLED，000018 為 COMPLETED，九單均無待辦。未發現新缺陷。

### 2026-12-28　BP-05 特殊核決配置補驗

- NEW-007　QA_N78_1798442060504 引用既有請購核決權限，以 100,000 元測試。ASSIGNEE、CANDIDATE 均被發布檢查攔截。SEQUENTIAL 發布成功，流程 4e890292-028e-11f2-8c76-902e16ae3e2d 由 fm00830 → fm00800 → fm00100 核准。三個帳號每關僅當關一筆待辦，末關後 COMPLETED、待辦 0 筆。
- NEW-008　獨立權限第一條指定 fm00830，第二條自 50,000 元起要求 EXACT 層級。49,999 元僅命中第一條。100,000 元因第二條缺主管，預覽為 NOT_FOUND、無候選人，試圖發布亦遭阻擋。改以低額發布後再送高額，營運畫面顯示規則序號 2 與缺人原因，可開啟異常處理面板。未執行管理員改派或終止。補齊層級、符合後停止及明確備援以解析器測試驗證。
- NEW-058　上述異常單撤回後發現 OPEN 殘留，修正及新單回歸見 [BUG 主清單](BUG_AUDIT_NEW.md#new-058)。測試流程與表單已停用，已發布版本引用的兩筆限時測試權限均已到期。未修改既有請購配置。後端 Fm*Test 共 722 項通過。

## BP-06　Data Action System Task（2026-12-27）

A01 tester 使用獨立流程 QA_BP06_1798373870118，沿用 BP-02 的 FM_GET_ORG_PATH v1 映射。請求 orgUnitId 取自 FORM_DATA.orgId，回應 orgPath.unitCode 寫回 FORM_DATA.unitCode。

- 發布檢查分別拒絕未發布的 v999999、表單不存在的 FORM_DATA.missingField，提示含版本或欄位名稱。恢復 v1 和有效欄位後發布成功。
- 實例 89de5ed2-01ef-11f2-a7a4-902e16ae3e2d、89fbd1f9-01ef-11f2-a7a4-902e16ae3e2d 送入不同組織 ID，資料庫確認舊值 old 依序被 00001、00002 取代，保留前導零。兩筆執行稽核均為 v1、SUCCESS、未回滾，表單快照由 SUBMIT 修訂 1 更新到 SYSTEM_TASK_APPLY 修訂 2，後續待辦均派給 fm00830。
- 驗證後撤回兩筆，確認 CANCELLED、無待辦，流程與表單主檔均已停用。FmDataActionTaskPublishValidatorTest、FmDataActionTaskDelegateTest 共 4 項通過，未發現新缺陷。

## BP-07　流程驗證與錯誤提示（2026-12-27）

A01 tester 透過設計器 API 重測 QA_BP07_1798374158054。核對 API 回傳訊息，未逐項檢查畫面呈現。

- 儲存草稿時攔截 5 種異常。review 缺輸入或輸出連線時指出節點與方向（NEW-056），缺開始或結束事件時說明必要數量，排他閘道缺預設路徑時指出 gate 與 Default Flow。
- 發布時攔截 4 種異常。缺指派規則、表單綁定或任務政策時指出 FIXED_ACCOUNT，缺啟動政策時提示至少需要一筆允許啟動的規則。
- 同一草稿補齊後發布成功，測試流程與表單均已停用。BPMN 設計驗證、流程發布、閘道路由及 Data Action 發布共 32 項後端測試通過。

### 2026-12-28　BP-07 瀏覽器提示補驗

A01 tester 使用 Chrome（1600 × 1100）操作 QA_BP07_1798438871996。透過畫面按鈕儲存及確認發布，在瀏覽器送出草稿時代入測試配置，由本機後端實際驗證。此次核對提示呈現，未逐項在畫布建立異常圖形。

- 5 種儲存錯誤及 4 種發布錯誤均顯示後端回傳的完整訊息。缺表單時，畫面分行顯示節點規則筆數與流程未綁定表單兩項原因。
- 填入測試申請人 tester 與表單 JSON 後，確認 4 項發布提示均無額外的 Resolver Preview 錯誤。補齊配置後發布成功，測試流程與表單均已停用。

## 既有成果與範圍

- [原定 8 項延伸測試](BUG_AUDIT_NEW.md#設計器延伸測試清單)涵蓋 Groovy 生命週期、表單版本、條件分支、平行閘道、複雜元件、併發修改、BPMN 匯出匯入及表單自訂 JavaScript。
- **Groovy 跨功能組合屬過度延伸，暫時不測試。** 保留平行簽核既有回歸，不新增 Groovy 搭配加簽、轉派或代理的測試。
- [BUG 主清單](BUG_AUDIT_NEW.md)中的 NEW-005（立即結案狀態）、NEW-013（明細附件核准）及 NEW-014（補件附件操作）已於 2026-12-28 另案修正並通過 A01 實單驗收。

## 最終驗收結論

2026-12-27　本輪 13 項均有驗收結果。已修正 NEW-051～056，保留以下例外，不自動擴增組合測試。

- WF-04 已於 2026-12-28 通過 NEW-009 回歸。BP-05 的特殊核決配置 NEW-007、008 已修正並通過補驗。
- BP-04 已於 2026-12-28 補驗職務實派並修正 NEW-057。BP-05 已於 2026-12-28 完成請購 v1 八個金額邊界的實派補驗。
