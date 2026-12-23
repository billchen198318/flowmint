# FlowMint 電子表單簽核問題清單

2026-12-20｜內部電子表單與簽核流程

簽核回歸測試請見 [40-簽核流程實測與回歸測試紀錄](backend/doc/40-簽核流程實測與回歸測試紀錄.md)，可查閱[測試順序與進度](backend/doc/40-簽核流程實測與回歸測試紀錄.md#測試順序)、[實測單號](backend/doc/40-簽核流程實測與回歸測試紀錄.md#已完成的瀏覽器實測)及[併發問題與回歸範圍](backend/doc/40-簽核流程實測與回歸測試紀錄.md#併發問題與回歸範圍)。

<a id="new-033"></a>

## NEW-033　候選人發起平行加簽後無法取消【已修正，原批次回歸通過】

2026-12-23，PO-A01-202612-000002（流程 ID `70adfe1c-fec1-11f1-8a33-902e16ae3e2d`）第三批。fm00610e01 發起後，尚無人回覆，填寫取消原因送出，收到「原簽核 Task 不存在或不屬於目前操作者」。原任務為候選人模式，尚無指定承辦人。發起使用 `taskCandidateOrAssigned`，但 `FmParallelAddSignCancelService` 使用 `taskAssignee` 查不到原任務。

**修正與回歸**　鎖定批次後重新檢查發起人、狀態、回覆數及原任務，使用 `taskCandidateOrAssigned` 核對權限。原第三批已取消，兩人舊頁均無法提交，原任務恢復核決。另以單元測試涵蓋其他候選人、失去資格及等待鎖時已有回覆。

<a id="new-032"></a>

## NEW-032　平行加簽同時回覆時一人收到資料庫例外【已修正，兩輪併發通過】

同單第二批，fm00830、fm00710 各自開啟待辦選同意，瀏覽器同時放行兩筆完成請求。fm00710 成功，fm00830 收到 `FmTaskParallelAddSignMapper.incrementResult` 的 MariaDB「Record has changed since last read」及 SQL 內容。資料庫為 WAITING 1/2，fm00830 仍為 PENDING。重新開單送出後成為 COMPLETED 2/2，兩批合計兩筆完成歷程。

**修正與回歸**　回覆及取消交易使用 READ_COMMITTED，依租戶與批次 OID 執行 SELECT FOR UPDATE 後讀取計數及版本。發起、完成及取消 API 使用 workflowError 隱藏非業務例外。第四及第五批各同時放行兩人的請求，均一次成功。兩批合計新增四筆同意、兩筆完成，未殘留子任務。

<a id="new-031"></a>

## NEW-031　平行加簽待辦顯示其他採購單的單號【已修正，兩張原單回歸通過】

同單第一批，兩名加簽人的工作台均顯示 PO-A01-202612-000001，點入後詳情流程 ID 卻屬於 PO-A01-202612-000002。兩筆子任務的 `PROC_INST_ID_` 為 NULL。`FmTaskRuntimeLogicServiceImpl` 先用空流程 ID 查詢，`FmProcessInstanceMapper.xml` 省略該條件，取到租戶內首筆流程，跳過以成員和批次反查流程的分支。

**修正與回歸**　子任務從待回覆成員及對應批次取得流程，核對帳號、租戶和父任務。空流程 ID 不執行查詢。兩張單的兩位成員均可依正確單號找到待辦，詳情流程 ID 符合原單。

<a id="new-030"></a>

## NEW-030　將全部 140 條 MariaDB CHECK 移至 Java【P0 最高優先｜本機已移轉，待新建庫與加簽回歸】

**2026-12-23 本機結果**　已用 MariaDB 命令套用[移轉腳本](backend/doc/migrations/2026-12-23-new-030-java-validation.sql)。53 張受影響的表合計仍為 785 筆，CHECK 從 140 降至 0。全部 `fm_*` 表仍有 59 個主鍵、98 個唯一約束、8 個外鍵。674 項 Fm*Test 通過。隔離庫驗證與[回復腳本](backend/doc/rollback/2026-12-23-new-030-java-validation.sql)使用條件見第 41 篇。尚待重新匯出安裝檔、重建測試庫並執行循序與平行加簽回歸。

**優先處理**　先統一 `fm_task_action.ACTION_TYPE` 的 Java 驗證。[NEW-029](#new-029) 已證實，Java 支援的加簽動作若未同步納入資料庫 CHECK，完成加簽就會回滾。本機補丁已解除該次阻塞，仍需防止日後新增代碼時再次發生。

**盤點範圍**　2026-12-23 在本機 MariaDB 查得 59 張 `fm_` 表，其中 53 張有 CHECK，共 140 條。詳見 [41-MariaDB 檢查限制與 Java 移轉評估](backend/doc/41-MariaDB檢查限制與Java移轉評估.md)，含逐條條件、分類及 Java 對照位置。盤點時流程與簽核歷程均為空，尚未逐項驗證寫入。

**處理順序**

1. 優先評估 A 組 9 條可擴充代碼。先涵蓋起單、一般簽核與平行加簽的 21 個歷程代碼，另保留各操作的權限及狀態檢查。
2. 依序移轉 B 組 14 條流程政策、C 組 23 條狀態、D 組 37 條固定值與 E 組 57 條資料完整性規則。各組均由 Java 驗證。
3. 每批核對 API、批次、匯入、排程及直接 SQL 寫入來源。先部署 Java 驗證，限制繞過驗證的寫入，再以新 migration 移除對應 CHECK，同步更新新安裝定義。

**驗收**　每項記錄 Java 驗證位置、測試結果及移除版本。首項須驗證合法動作可寫入，未知、過長及未授權動作被 Java 拒絕，失敗時交易完整回滾，舊歷程仍可讀取。新建庫與升級庫均須通過循序、平行加簽回歸。依[資料庫規範](backend/doc/13-資料庫規範.md)確認沒有新增 CHECK，全部移轉後兩種環境的 `fm_*` CHECK 均為零。

<a id="new-029"></a>

## NEW-029　循序加簽可以發起，完成加簽時資料庫拒絕寫入歷程【本機已套用 SQL，循序加簽通過】

2026-12-23，A01 採購單 `PO-A01-202612-000001`，流程 ID `07663c24-fea7-11f1-9c1d-902e16ae3e2d`，供應商資格審查 `supplierReview`，任務 ID `28980234-fea7-11f1-9705-902e16ae3e2d`。

**重現**　fm00610 以測試請購單 PR-A01-202612-000003 建單並完成採購承辦確認。fm00610e01 從候選待辦發起加簽給 fm00830，填寫理由及意見後成功。fm00830 開啟同一待辦，填寫意見並按「完成加簽」及「確認送出」。

**實際與原因**　`/tasks/complete-add-sign` 回傳 E，畫面顯示資料庫錯誤。後端[寫入 ADD_SIGN_COMPLETE](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L615) 時遭 `CK_FM_TASK_ACTION_TYPE` 拒絕。本機 MariaDB 及 [flowmint.sql](backend/doc/flowmint.sql#L4935) 均允許 ADD_SIGN，缺少 ADD_SIGN_COMPLETE。回滾後原任務仍為 PENDING，Owner 為 fm00610e01，承辦人為 fm00830。只有一筆 ADD_SIGN，沒有完成動作、完成快照或指派異常。

**實測**　本機已套用[限制更新腳本](backend/doc/migrations/2026-12-23-task-action-type.sql)，原單從 fm00830 完成加簽後交還 fm00610e01。暫存表驗證七個新增代碼可用、非法代碼被拒絕。新安裝 SQL 由使用者另行匯出。平行加簽端到端與錯誤回應遮蔽仍待驗證。

<a id="new-028"></a>

## NEW-028　總務退回請購單後，補件重送成功但主管待辦無人可簽【已修正，兩條路徑與原單回歸通過】

2026-12-23，A01 資料庫重設後，請購流程 v1。單號 PR-A01-202612-000001，流程 ID `c69919d8-fea4-11f1-8280-902e16ae3e2d`。與 NEW-027 同號，流程 ID 不同。

**重現**　tester 送出辦公用品請購，fm00830 核准，fm00820 退回申請人補件。tester 修改主旨、第二項數量由 5 改為 6，含稅總額由 472.50 變成 525，專案總額 600，重新送出。

**實際**　畫面顯示簽核處理完成，RESUBMIT 一筆，版次 2 → 3。流程 RUNNING、表單 SUBMITTED。新建的 departmentApproval 待辦無承辦人、無候選人，fm_assignment_incident 留下 OPEN / RESOLVER_FAILED，訊息為「套用自簽與重複簽核政策後沒有可指派的簽核人」。保留現場，未改派。

**原因與對照**　[指派監聽器](backend/app/src/main/java/org/qifu/fm/flowable/FmTaskAssignmentListener.java#L380) 按流程 ID 查詢全部 APPROVE。MERGE_CONSECUTIVE 排除最後核准人，未區分退回前後的輪次。總務退回時最後核准人是唯一主管 fm00830。採購退回的對照單 000002 最後核准人是 fm00820，重送後主管仍能收到待辦並完成後續流程。

**修正**　MERGE_CONSECUTIVE 與 SKIP_ALREADY_APPROVED 只採計最後一次 RESUBMIT 後的核准。另在原單重試時發現 Flowable 指派後再儲存舊 Task 會發生版本衝突。[異常處理服務](backend/app/src/main/java/org/qifu/fm/logic/impl/FmIncidentOperationsLogicServiceImpl.java) 改在同一交易內先清除異常類別並存檔，再執行指派。重試與人工改派共用此順序。

**2026-12-23 回歸**　[兩條補件路徑](backend/doc/40-簽核流程實測與回歸測試紀錄.md#補件重送) 新單 000003、000004 均由 fm00830 重新核准。原單 000001 經 tester 執行「重新解析 Retry」後異常為 RESOLVED。三張均結案，無殘留待辦或執行實例。84 項相關測試通過，含同輪重複簽核與多次補件。人工指定改派未另做瀏覽器驗證。

## NEW-026　名片校稿已指派，申請人仍無法操作確認欄位【已修正，原單結案通過】

2026-12-22，A01 重建資料庫後，tester 送出 BC-A01-202612-000001。fm00830 主管及 fm00820 行政審查通過後，申請人收到 applicantProofConfirmation 待辦。此處 NEW-019 指派已正常，但校稿決定與最終確認均為 disabled，不能選擇 CONFIRM 或勾選確認，未進入印製授權。

**原因與修正**　fm_task_form_rule 將 proofDecision、finalProofConfirmed、proofComment 設為 EDIT，但 proofPanel 繼承預設 READ，Form.io 將父層停用狀態傳給所有子欄位。[欄位權限處理](frontend-v-nx/composables/useTaskFieldPolicy.ts) 已改為先檢查子欄位。含可編輯欄位的版面元件不再因預設 READ 鎖住整個區塊，明確設定的父層限制及其他欄位權限仍保留。無需 SQL 補丁。

**驗證**　正式建置成功，前端 38 項測試通過，包含[新增 4 項權限測試](frontend-v-nx/tests/task-field-policy.test.mjs)。Playwright 重開原單，僅上述三個表單欄位可編輯。tester 選擇 CONFIRM 並勾選最終確認，fm00820e01 完成模擬印製授權。MariaDB 複查 2026-12-22 19:14:20 已 COMPLETED，Flowable 無殘留待辦、執行實例或指派異常。未實際印製。

**另待確認**　申請印量 printQuantity 為 100，授權印量 authorizedQuantity 空白仍可結案。需釐清未另填時是否沿用申請印量。

<a id="new-027"></a>

## NEW-027　請購財務核准時金額核決人清單為空，核准回滾【已修正，實際財務核准結案】

2026-12-22，A01 重建後新單 PR-A01-202612-000001（舊資料庫也曾使用相同單號），流程 ID a01cd794-fdf7-11f1-a917-902e16ae3e2d。tester 申請辦公用品，OPEX、預算內，含稅 472.50、專案總額 600。主管 fm00830、總務 fm00820、採購 fm00610 均成功。fm00710 兩次確認財務核准皆在 amountApproval 的 multiInstanceAccounts 失敗，財務核准未寫入，原待辦保留。

[派送程式](backend/app/src/main/java/org/qifu/fm/flowable/FmTaskAssignmentListener.java#L331) 原本將「核決人全已簽過」也當成無人可派。本單未滿 50,000 元，命中第一條核決規則即停止，經理 fm00830 已在部門關核准。

依 SKIP_ALREADY_APPROVED 政策，單一且無備援的 APPROVAL_AUTHORITY 依序簽核，在核決名單完整、非空且不含申請人的前提下，若所有人於同租戶同流程已有 APPROVE 且結果為 APPROVED，允許 Flowable 略過重複關卡。仍有人未簽就保留其待辦。缺人或清單截斷時不允許用這項例外放行。NEW-008 部分解析成功且還有人可派的情況仍另案追蹤。只改 Java，無需 SQL patch。

2026-12-22 用 Playwright 由 fm00710 在原單按下核准並確認送出。MariaDB 查得財務核准 1 筆，沒有重複的金額核決，19:21:54 結案，待辦、執行中節點與指派異常各 0 筆。之後補上清單完整性防護，以 Flowable 引擎測試模擬完整、部分已簽、自簽及解析不完整情境，未另發新單。補強後重新執行後端 Fm*Test，658 項全部通過。

## NEW-025　請購單主管核准時提示申請人姓名必填【已修正，主管實際核准通過】

在 A01 用 fm00830 開啟 PR-A01-202612-000001，選核准、輸入意見並確認送出。畫面顯示「申請人姓名 is required」，沒有發出 /tasks/action 請求。資料庫 fm_form_data 已保存 applicantName 為林冠宇。簽核模式未載入員工選項，但 onFieldChange 仍從空清單查找申請人，將姓名覆寫為空白。

**修正與驗證**　匯入 flowmint.sql 後，執行 [NEW-025 補丁](backend/doc/migrations/2026-12-22-new-025-purchase-task-applicant.sql)。A01 請購 V1 在 RUNTIME_TASK 略過申請人及任職變更處理。MariaDB 更新 1 筆，重跑 0 筆，兩次檢查皆為 OK。Playwright 開啟與重整原待辦均保留林冠宇，未重新查詢任職。fm00830 實際核准原單成功，簽核 API 回傳 Y，資料庫已記錄 departmentApproval 的 APPROVE。送單與核准快照的含稅金額 472.50、專案總額 600 均一致。已進入 generalAffairsReview，候選人 fm00820、fm00820e01，無指派異常。未執行總務核准。

## NEW-024　申請明細頁處理多行文字時出錯【已修正，明細重測通過】

**修正前**　tester 兩次開啟上述請購單明細時，瀏覽器均回報 (u.rows || []).forEach is not a function。frontend-v-nx/pages/requests/[id].vue 的 hydrateComponents 將數字行數當作表格列。此處與 NEW-021 起單頁的附件掃描是不同程式路徑。

**修正與驗證**　申請明細與起單頁共用表格列判斷，略過多行文字的數字行高。正式建置成功，前端 34 項測試通過，包含表格及明細列附件測試。Playwright 使用 tester 首次開啟及重新整理 PR-A01-202612-000001，均無瀏覽器錯誤。主旨、用途、明細 200 與 250、含稅總額 472.50、專案總額 600 均正確。當時只測明細。後續 NEW-025 已修正並通過主管核准，重建資料庫後的新單結案紀錄見 NEW-027。

## NEW-023　請購單拒絕有效的申請人與申請部門【Java 已修正，實際送單通過】

**修正後驗證**　2026-12-22，起單時以後端查核的申請人與有效任職比對頂層動態選項，後續更新以已保存的身分為準。固定選項及巢狀欄位不放寬。後端 658 項測試通過。tester 成功送出 PR-A01-202612-000001，首關指派 fm00830，無指派異常。快照明細 200、250，稅額 22.50，含稅 472.50，專案總額 600。主管核准曾受 NEW-025 阻擋，套用補丁後已通過。

**重現方式**　A01 使用 Playwright 以 `tester` 起單，沿用動態載入的林冠宇及資訊部主要任職。選辦公用品、OPEX、預算內。兩筆明細分別為 2 × 100 與 5 × 50，未稅 450，稅額 22.50，含稅 472.50，手動設定專案總額 600。

**修正前結果**　前端檢核通過。實際呼叫 `/api/fm/requests/submit` 後回傳 `success=E`，訊息為「表單資料驗證失敗：申請人 不是允許的選項；申請部門 不是允許的選項」。未取得單號。MariaDB 複查流程實例、表單資料、待辦、簽核動作與指派異常均為 0 筆。尚未進入主管簽核。

**原因**　已發布的請購單中，`applicantAccount`、`applicantAssignmentId` 都是必填下拉欄位，`dataSrc=values` 且只保存空白選項。畫面透過 Data Action 載入實際選項，[後端驗證器](backend/app/src/main/java/org/qifu/fm/domain/runtime/FmFormSubmissionValidator.java#L254) 卻對照已保存的固定清單，導致有效值被拒絕。

**驗收建議**　後端應依租戶、申請人及有效任職核對動態選項。測試有效選項可送單，其他人任職、跨租戶、失效任職及非法固定選項仍會被拒絕。採購單 `sourceRequestNo` 及驗收單 `purchaseOrderNo` 也缺少有效靜態選項，須有來源單後另行實測，暫不列為已重現。

## NEW-022　請購單專案總額首次自動帶入後未隨明細更新【疑似 Bug，前端阻擋已重現，待確認業務規則】

**2026-12-22｜A01 試填紀錄**　使用 Playwright 以 `tester` 試填請購單，幣別為 TWD，稅率為 5%。全程未手動修改專案總額，未送單或簽核。

| 操作 | 本次含稅總額 | 專案總額 |
| --- | ---: | ---: |
| 首筆輸入 3 × 100 | 315 | 315 |
| 首筆數量改為 2 | 210 | 315 |
| 新增第二筆 4 × 50 | 420 | 315 |
| 刪除第二筆 | 210 | 315 |

**已觀察到的行為**　客製 JavaScript 僅在 `projectTotalAmount` 不大於 0 或無有效數值時，自動帶入 `totalAmountTwd`。送出前檢核另要求專案總額不得低於本次含稅總額。

**送出前檢核實測**　A01 的 tester 選擇辦公用品、OPEX、預算內。第二列新增後，含稅總額為 420，專案總額仍為 315。點擊送出時顯示「專案總額不得低於本次請購含稅總額」，未發出送單請求。手動將專案總額改為 600，再把第二列數量改為 5，含稅總額變為 472.5，專案總額仍為 600。再次送出通過前端檢核，Playwright 攔截送單請求，未建立流程。

**待確認**　依[請購單規格](backend/doc/23-請購單流程與表單配置規格.md)，專案總額可能涵蓋多張請購單。需確認尚未手動修改時，預設值是否應隨明細更新。NEW-023 修正後手動填入 600 已成功起單，後續核決路由尚未驗證。

## 2026-12-22　A01 名片實測更新

NEW-019、NEW-020 均已用 Playwright 實際送單重現。NEW-019 已套用 SQL 並以新單驗證，NEW-020 已修正後端並以名片新單驗證。原兩單皆為 `RUNNING`，目前任務無直接指派人或候選人。兩筆指派異常均為 `OPEN / RESOLVER_FAILED`，訊息為「套用自簽與重複簽核政策後沒有可指派的簽核人」。下方 12 月 20 日的分類為歷史紀錄。

新單驗證不會自動復原既有異常。兩張原單均保留，尚未重派或結案。

## NEW-021　公司名片申請頁空白，無法填寫或送出【已修正，2026-12-22】

**重現方式**　在 A01 用 `tester` 或 `tiffany` 登入，從工作台進入申請中心，開啟公司名片申請流程。兩個帳號首次開啟及重新整理後都只看到標題，沒有欄位與送出按鈕。`/api/fm/requests/start/load` 回傳 HTTP 200、`success=Y`，瀏覽器報錯 `(s.rows || []).flatMap is not a function`。

**原因**　名片單 V1 有 9 個多行文字欄位，其中「申請原因」的 `rows` 是數字 3。附件掃描將它當成表格列陣列，程式在呼叫 `Formio.createForm` 前中斷。原本掃描在錯誤處理範圍外，畫面也沒有重試提示。

**修正**　[附件掃描與欄位展開](frontend-v-nx/composables/useRuntimeAttachments.ts) 共用表格列檢查，略過數字高度，保留表格內附件。[起單表單初始化](frontend-v-nx/composables/useRuntimeForm.ts) 將結構解析、附件掃描與表單建立納入既有錯誤提示和重試機制。

**驗證**　正式建置成功，前端 32 項測試通過，包含[新增的兩項回歸測試](frontend-v-nx/tests/runtime-attachments.test.mjs)。以 Playwright 操作 Chrome 重測上述兩個帳號，均看到送出申請按鈕，且可填寫英文姓名和申請原因。此次填表驗收未送單。後續實際送單結果見 NEW-019、NEW-020。

## Codex 修正備註（2026-12-20）

> **本輪僅限 NEW-017、NEW-010。其餘 18 項暫緩修正。** 除非使用者另行明確指定，請勿順帶修改暫緩項目的程式、流程配置或資料庫。下方的重現步驟、修正建議與驗收條件只供複核，完成兩項後即停止。

**本輪 2 項程式修正及回歸測試均已完成。** 判定依據是已重現錯誤輸出、能定位程式原因，且預期結果不依賴公司核決制度。確認範圍限下表所列行為，尚未完成正式環境端到端驗收。

| 編號 | 已確認的錯誤 | 後續修正位置 |
|---|---|---|
| NEW-017（已修正、回歸通過） | 查 12 月 5 日的核准紀錄，竟列出 1 日退回、10 日核准的單據 | [我的流程紀錄查詢](backend/app/src/main/resources/org/qifu/fm/mapper/FmProcessInstanceMapper.xml#L324) |
| NEW-010（已修正、回歸通過） | 重設試跑時，已清空的資料再次被舊金額 777 覆蓋 | [表單設計器](frontend-v-nx/pages/fm_prog005d0001/components/FormDesigner.vue#L341) |

NEW-017 與 NEW-010 已完成，本輪結束。其餘 18 項維持暫緩。

- **特定配置已重現，暫緩**：NEW-007、008、009、013。現行 A01 四支流程未使用觸發組合，保留測試證據，不納入本輪修正。
- **配置衝突**：NEW-019。Java 測試重現了排除申請人的結果，不能據此認定通用派送程式錯誤。
- **待驗收或釐清**：NEW-001～006、011、012、014～016、018、020。部分已有模擬或靜態證據，尚不足以直接指定修法。NEW-011 只確認發布讀取已存草稿，尚須釐清未儲存時的操作契約。

## A01 本機 MariaDB 配置複核（2026-12-20）

**先看本節。** 下方 NEW-001 至 018 是歷次檢查情境，不能當成 18 起現場故障。現行金額規則不符合 NEW-007、008 的觸發條件。最先要確認的是名片校稿的本人指派衝突（NEW-019），以及部門主管自己送單時的派送（NEW-020）。

使用 MariaDB CLI 在唯讀交易查詢本機 flowmint。A01 的請購、採購、驗收、公司名片各有一個已發布 V1，均有對應的 Flowable 定義。共 42 個任務政策、4 張已發布表單。fm_process_instance、fm_task_action、fm_form_data、fm_attachment、fm_assignment_incident、ACT_RU_TASK、ACT_HI_PROCINST 均為 0 筆。以下是配置及程式證據，無法據此判定有使用者實際遇過。

### 實際金額配置

請購與採購的 amountApproval 各引用一套核決權限，均比對 form.totalAmountTwd。兩套共 10 條啟用規則，全部為 UP_TO_LEVEL，派送為 SEQUENTIAL，每條符合後停止。另兩條固定帳號規則未被這兩關引用。

| 新台幣金額 | 逐級目標 |
|---|---|
| 未滿 50,000 | 經理 |
| 50,000 至未滿 100,000 | 處長 |
| 100,000 至未滿 200,000 | 副總 |
| 200,000 至未滿 300,000 | 總經理 |
| 300,000 以上 | 董事 |

因此 99,999 元目標為處長，100,000 元已是副總。這是主管鏈的目標層級，實際名單還要套用任職、跳級、自簽及 SKIP_ALREADY_APPROVED。直接指定層級是另一種有效設計。以上對照僅適用於這兩個金額關卡。

### 前 18 項逐項核對

| 編號 | 本機判定 | 依據 |
|---|---|---|
| 001 | 有觸發條件 | 採購 exceptionApproval 為全員會簽，開放 higherApprovalComment 編輯及退回、駁回；對應群組有 5 位有效期間內的啟用成員。請購 investmentReview 則唯讀。 |
| 002 | 有觸發條件 | 四流程均有可編輯的補件節點。要在改過資料後重試原始起單才會觸發。 |
| 003 | 有觸發條件 | 採購的合約、財務差異、採購主管、供應商及技術確認五關同時開放轉派和循序加簽。 |
| 004 | 已修正 | 循序加簽後發起平行加簽已通過，代理路徑待測。 |
| 005 | 現況不適用 | 四份已發布 BPMN 的開始事件都直接進人工任務。 |
| 006 | 現況不適用 | 四份流程均無 serviceTask，結束前均為人工任務。 |
| 007 | 現況不適用 | 兩個逐級金額關卡均已配置依序派送，沒有使用單人派送。 |
| 008 | 現況不適用 | 兩套金額條件分段互斥，且每條命中後停止，不會累加第二條。缺位仍應依該條規則判斷。 |
| 009 | 現況未使用此路徑 | 4 張發布表單的 UI dataActions 綁定數為 0。均有 executeDataAction 客製腳本，不能將綁定元件的失敗推論到腳本。 |
| 010 | 已修正，元件測試通過 | 模擬 Form.io，未在正式草稿操作。 |
| 011 | 有草稿可觸發 | 12 筆 Data Action 草稿。無法由資料庫判定是否有人未儲存就按發布。 |
| 012 | 現況不適用 | 每支流程只有 V1，尚無同流程跨版本預覽。 |
| 013 | 現況不適用 | 已解析四張發布表單，附件均在外層，沒有明細列附件。 |
| 014 | 有觸發條件 | 驗收補件開放 deliveryAttachments、photoAttachments 等，名片補件開放 supportingAttachments，請購補件預設可編輯。須實測新檔能否交給下一關。 |
| 015 | 部分適用 | 採購有 8 關可轉派，其中 6 關排除自簽。兩個 ALL 會簽關均不開放轉派，原列同關重複承接情境不適用。 |
| 016 | 程式路徑存在 | 尚無已簽案件可查，須用只擔任簽核人的帳號驗證。 |
| 017 | 已修正，隔離測試通過 | 尚無真實前後兩次處理紀錄，不能稱為本庫已發生。 |
| 018 | 待測 | 已有平行加簽批次，尚未測試完成或取消後轉派。 |

### NEW-019　公司名片校稿指定申請人，政策卻排除本人　【已修正，新單派送通過】

**實測**　單號 `BC-A01-202612-000002`。申請人 `tester` 送單，主管 `fm00830` 與行政／品牌審查人員 `fm00820` 依序核准。流程進入 `applicantProofConfirmation` 後未指派給 `tester`，校稿無法繼續。

**已修正**　僅將名片校稿關卡的自簽政策從 `SKIP_TO_NEXT` 改為 `ALLOW`，保留 `FORM_ACCOUNT_FIELD` 與 `applicantAccount`。主管審核、行政審查及印製授權維持原政策。

**重新匯入**　匯入原始 flowmint.sql 後，在同一個資料庫執行 [NEW-019 補丁](backend/doc/migrations/2026-12-22-new-019-business-card-proof.sql)。本機首次更新 1 筆，重跑 0 筆，兩次皆查得 ALLOW。補丁不含測試單。

**修正後實測**　新單 BC-A01-202612-000003 由 tester 送出，fm00830 和 fm00820 依序核准。Playwright 確認 tester 收到並開啟校稿待辦，Flowable 指派人為 tester，無指派異常。驗證止於校稿待辦，未執行確認、退回或印製授權。

**修正前配置與 Java 重現紀錄。** 名片 V1 經 adminBrandReview 後進 applicantProofConfirmation。該關採 FORM_ACCOUNT_FIELD 讀 applicantAccount，最多 1 人，單人派送，自簽 SKIP_TO_NEXT，未設備援。表單腳本將申請人帳號寫入此欄。依[名片規格](backend/doc/31-公司名片申請單表單流程配置規劃.md#L174)，這一步應由本人確認。

以模擬的有效申請人及相同配置執行 [Resolver](backend/app/src/main/java/org/qifu/fm/domain/resolver/FmAssignmentResolverService.java#L510) 和[實際派送前選人方法](backend/app/src/main/java/org/qifu/fm/flowable/FmTaskAssignmentListener.java#L331)。先找到本人 1 人，移除後得到「套用自簽與重複簽核政策後沒有可指派的簽核人」。對照組僅在記憶體改成 ALLOW 即可解析。此結果限於走校稿分支，未執行整張單。

**驗收**　本人可收到校稿待辦並確認或退回行政；主管審核及印製授權仍按各自政策處理。優先核對該節點設定，勿全域放寬自簽。

### NEW-020　部門主管本人起單時，首關未指派上級主管　【已修正，名片新單派送通過】

**實測**　單號 `BC-A01-202612-000001`。申請人 `tiffany` 是人力資源部主管，上級部門有有效主管 `fm00800`。首關 `departmentManagerApproval` 排除本人後，未派給 `fm00800`。請購單尚未實測。

**已修正**　限單一啟用規則、直接指派（ASSIGNEE），針對 `INITIATOR_ORG_HEAD` 搭配 `SKIP_TO_NEXT` 的主管自簽情境，若本部門唯一候選人是申請人，沿上級部門尋找有效主管。同一人兼任上級主管時繼續往上找。記錄已走訪的部門，遇到循環或無可用上級時依缺位政策處理，無備援則建立指派異常。預覽、正式派送與異常重試共用此解析邏輯。原部門無主管時仍走既有備援，備援不得重新指派給本人。

**原配置複核。** 名片 departmentManagerApproval 及請購 departmentApproval 都用 INITIATOR_ORG_HEAD、SKIP_TO_NEXT，沒有備援。查到 34 名有效員工的主要任職部門與其正式主管部門相同，並有有效租戶帳號。這是可能符合條件的人數，不是異常筆數。

修正前，[主管解析](backend/app/src/main/java/org/qifu/fm/domain/resolver/FmAssignmentResolverService.java#L741) 只回傳首位部門主管。[自簽過濾](backend/app/src/main/java/org/qifu/fm/flowable/FmTaskAssignmentListener.java#L346) 移除本人後不再向上尋找。若唯一候選人為本人，即使有上級也可能進入指派異常。[名片規格](backend/doc/31-公司名片申請單表單流程配置規劃.md#L189) 明訂此時應找下一級。請購同樣有此路徑，是否需要自動上尋須依其制度判定。

**修正後實測**　Playwright 使用 tiffany 送出名片單 BC-A01-202612-000004，申請明細與 Flowable 均確認首關直接指派給 fm00800，無指派異常。測試停在首關，未核准。原單 BC-A01-202612-000001 仍為 OPEN，未執行重試。後端 Fm*Test 共 655 項通過，包含一般員工、主管兼任、最高主管、循環、備援與會簽重試。此修正只需更新後端，不需 SQL 補丁。

---

## 前三輪檢查範圍（歷史情境，適用性見上表）

「—」表示這次查看的路徑未找到足以列案的問題。未逐行檢查所有程式，也未實測所有流程組合。

| 單元 | 本次檢查的業務情境 | 對應問題 |
|---|---|---|
| 01 組織人員 | 任職期間、主管任職及重疊 | — |
| 02 簽核人 | 主要部門、主管順位、群組成員有效期及核決條件 | 007、008 |
| 03 表單 | 草稿、發布、舊流程沿用表單版本及試跑 | 010 |
| 04 流程設計 | 發布、分支連通性、起單即結束、候選人預覽 | 005、007、012 |
| 05 申請中心 | 起單資格、版本、重複送單 | 002、005 |
| 06 欄位 | 可編輯與唯讀欄位、表單版次與明細附件 | 001、013 |
| 07 簽核 | 核准、駁回、退回及補件重送 | 001、002 |
| 08 撤回與取消 | 申請人、實際發起人及進行中狀態 | — |
| 09 多人簽核 | 多人指派、逐級簽核、會簽人先後修改同一張單 | 001、007、008、015 |
| 10 加簽 | 循序回覆、平行加簽發起與等待 | 003、004、018 |
| 11 代理及轉派 | 回覆後再轉派、管理員改派限制 | 003、004、015、018 |
| 12 條件分流 | 條件欄位、表單更新、直接走到結束的分支 | 005 |
| 13 附件 | 上傳、起單綁定、明細列、補件與下載 | 013、014 |
| 14 Data Action | 草稿版本隔離、發布、表單回填與快照 | 009、011 |
| 15 系統任務 | Groovy 背景執行、表單回寫及最後一步結案 | 006 |
| 16 單號 | 送單取號、流水號更新及上限 | — |
| 17 待辦與已辦 | 待辦歸屬、申請紀錄及目前節點 | 003、005、016、017、018 |
| 18 歷程 | 送單、簽核快照、加簽回覆對象 | 001、003 |
| 19 通知 | 指派、到期提醒、流程完成通知 | 006 |
| 20 外部拋單 | 重複請求比對與共用起單流程；外部另存原請求摘要，未將 002 推論到外部 | 005（共用路徑） |
| 21 異常處理 | 多人指派失敗重試、管理員終止及清理 | — |
| 22 AI 簽核解說 | 讀取待辦、啟用中的服務及解說存取紀錄 | — |

**第一輪後端測試證據**　從 backend 執行 mvn -o -q -pl app -am "-Dtest=org.qifu.fm.**.*Test" -Dsurefire.failIfNoSpecifiedTests=false test。首輪缺少 QIFU_JWT_SECRET，僅在測試程序設定臨時值後重跑，177 個測試類別、649 項通過、0 失敗、0 略過。這些既有測試未涵蓋下列所有跨步驟情境。未在公司資料庫建立測試單。

## NEW-001　會簽人可能依舊畫面駁回已更新的單據　【暫緩修正】

**影響**　簽核人看到的內容可能和駁回紀錄保存的內容不同。駁回會結束整案，退回也有相同的版本檢查缺口。

**重現步驟**

1. 設定甲、乙兩人全員會簽，允許編輯補充說明及駁回。兩人同時開啟同一張單，當時缺少說明。
2. 甲補上說明並核准。乙保留原畫面，待甲成功後，以「缺少說明」駁回。
3. 查看流程狀態及乙的簽核快照。另用一張允許退回的單測試退回補件。

**依程式判斷**　乙送出的表單版次已落後，但系統仍會使用甲更新後的表單記錄乙的動作，再執行駁回或退回。兩人不必在同一瞬間按下按鈕。

**驗收標準**　表單已更新時，先請乙重新載入確認，保留待辦，不留下已完成的駁回或退回紀錄。重新確認後才依節點政策處理。

**依據**　[會簽指南](backend/doc/27-正式會簽配置與實作指南.md#L140) 允許開放部分欄位。[待辦頁](frontend-v-nx/pages/tasks/%5Bid%5D.vue#L360) 只在核准與補件重送時附表單，其他簽核動作仍送出版次（第 448 行）。[簽核處理](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L308) 只在附表單時檢查版次，第 693 行又禁止駁回及退回附表單。第 334–349 行先保存快照再執行動作。

## NEW-002　補件改過內容後，重試原起單請求可能被誤判為另一張申請　【暫緩修正】

**影響**　送單端若未收到第一次的成功回覆，稍後重試可能拿不到原單號。此情境下原單仍存在，重試本身不會多建一張單。

**重現步驟**

1. 在申請中心起單，保存第一次送單的完整內容與送單識別碼（Idempotency-Key）。
2. 主管退回。申請人更正金額並補件重送，流程回到簽核中。
3. 以同一帳號、同一識別碼重送第 1 步完全相同的起單請求。此步是重試原始起單，與再次按補件按鈕不同。

**依程式判斷**　系統拿補件後的金額比對第一次送單的金額，會回報識別碼已用於不同請求。簽核人修改可編輯欄位後也有相同問題。

**驗收標準**　以第一次送單內容為準。原請求重試應取得原單號及流程識別碼，保留補件結果。若沿用原識別碼卻改送補件後的金額，應拒絕。兩種情況都不新增流程。

**依據**　[README](README.md#L685) 與 [API 規格](backend/doc/08-API規格.md#L130) 要求同識別碼、同內容回傳原結果。[起單比對](backend/app/src/main/java/org/qifu/fm/logic/impl/FmProcessRuntimeLogicServiceImpl.java#L752) 使用目前表單內容，而[補件儲存](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L727) 會改寫該內容。舊清單 BUG-140 覆核的是流程版本或狀態改變後的重試，這裡即使流程版本不變也會發生。

<a id="new-003"></a>

## NEW-003　轉派後再次循序加簽，待辦可能回到已轉出的人　【已修正，原單回歸通過】

**重現**　節點允許轉派及循序加簽。甲請乙加簽，乙回覆後，甲把待辦轉派給丙。丙再請丁加簽，丁回覆。檢查甲、丙的待辦和第二次回覆歷程。

**影響**　第二次應回給丙核決，但程式沿用第一次的甲，丙失去待辦，甲可能重新取得核決權。單純第一次加簽不涉及此問題。

**依據**　[簽核處理](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L430) 第 430 行轉派只改目前處理人，第 576、606–616 行再加簽及回覆時使用既有 Owner。核對專案所用 Flowable 8.0.0 原始碼，DelegateTaskCmd 只在 Owner 空白時設定，ResolveTaskCmd 將待辦交還 Owner，AddIdentityLinkCmd 分別處理轉派與 Owner 變更。[會簽指南](backend/doc/27-正式會簽配置與實作指南.md#L19) 要求由原簽核人核決。

**2026-12-23 修正與回歸**　[循序加簽](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L753) 在交付加簽前將 Flowable Owner 設為本次發起人。使用 NEW-029 的同一張採購單與任務重跑。fm00830 完成後交還 fm00610e01，再由 fm00610e01 轉派給 fm00820。fm00820 請 fm00710 加簽，回覆後修正前為 RETURNED_TO:fm00610e01，修正後為 RETURNED_TO:fm00820。舊歷程保留。fm00820 可開啟核決畫面，fm00610e01 待辦清單無該任務，直接開啟原連結也被拒絕。100 項相關測試通過，含[Flowable 引擎回歸測試](backend/app/src/test/java/org/qifu/fm/logic/impl/FmSequentialAddSignEngineTest.java)。

<a id="new-004"></a>

## NEW-004　循序加簽或代理已回覆，仍無法發起平行加簽　【已修正，循序加簽原單回歸通過】

**修正與回歸**　發起檢查只阻擋仍為 PENDING 的委派，保留原任務及使用者資格檢查。原單在 RESOLVED 狀態下成功發起，收到同意及不同意各一票後恢復核決。代理回覆留待第 9 項測試。

**2026-12-23 實測**　PO-A01-202612-000001（流程 ID `15534d71-fec1-11f1-8a33-902e16ae3e2d`）由 fm00610e01 加簽給 fm00830。回覆後原任務已交還 fm00610e01，`ACT_RU_TASK.DELEGATION_` 為 `RESOLVED`，沒有父任務。暫時啟用平行加簽後，原承辦人選 fm00830 和 fm00710 送出，收到「平行加簽只能由目前原始 Task 處理人發起」，未建立批次。代理回覆情境尚未實測。

**重現**　選一個同時允許循序與平行加簽的節點。甲請乙循序加簽，乙回覆後，甲重新開啟待辦並選平行加簽。也可用已完成一次代理回覆的待辦測試。

**影響**　畫面顯示平行加簽，送出卻被拒絕。原簽核人仍可核准，但無法再徵詢多人意見。

**依據**　[平行加簽規格](backend/doc/26-平行加簽規劃.md#L33) 限制正在代理或加簽中的任務。Flowable 8.0.0 的 ResolveTaskCmd 回覆後留下 RESOLVED 狀態。[待辦頁](frontend-v-nx/pages/tasks/%5Bid%5D.vue#L753) 依進行中的代理狀態及節點政策顯示按鈕，[發起檢查](backend/app/src/main/java/org/qifu/fm/logic/impl/FmParallelAddSignStartService.java#L90) 卻拒絕所有非空代理狀態，包含已回覆。

**驗收**　回覆前不得發起，回覆後符合節點政策便能發起，原加簽歷程仍可查閱。

## NEW-005　起單當下就走到結束的分支，申請仍顯示進行中　【暫緩修正】

**重現**　在測試流程設定條件分流，一條進主管簽核並綁定起單表單，另一條直接結束。用符合直接結束條件的資料起單。只適用於允許該分支發布且同步走完的流程。

**影響**　流程引擎已結束，申請中心仍可能顯示進行中，沒有下一位處理人。一般先停在主管待辦的路徑不受此時序影響。

**依據**　[起單服務](backend/app/src/main/java/org/qifu/fm/logic/impl/FmProcessRuntimeLogicServiceImpl.java#L426) 先啟動引擎，返回後才新增流程紀錄，第 876 行固定寫入 RUNNING。[完成監聽器](backend/app/src/main/java/org/qifu/fm/flowable/FmProcessCompletionListener.java#L35) 即時更新既有紀錄，若結束事件早於新增便沒有可更新的資料。[流程狀態更新](backend/app/src/main/resources/org/qifu/fm/mapper/FmProcessInstanceMapper.xml#L267) 只更新符合條件的既有列。

**驗收**　直接結束的單據在送出結果、我的申請和表單狀態均為已完成；另一分支仍為進行中且主管收到待辦。

## NEW-006　主管核准後由背景任務結案，可能漏發完成通知　【暫緩修正】

**重現**　開啟完成通知，設定「主管核准 → Groovy 系統任務 → 結束」。主管核准後等背景任務成功，比對流程狀態、表單狀態及申請人的通知。對照組為主管核准後直接結束。

**影響**　主管按核准時流程尚在執行，稍後系統任務成功結案時只更新流程狀態。表單可能仍是已送出，申請人和代送人也未收到完成通知。

**依據**　[通知規格](README.md#L772) 列有流程完成通知。FmGroovyRuntimeBpmn 第 55 行設定非同步執行。[簽核處理](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L364) 第 364–368、655–674 行只在當次操作已結案時更新完成表單並發通知。[完成監聽器](backend/app/src/main/java/org/qifu/fm/flowable/FmProcessCompletionListener.java#L44) 僅更新流程紀錄。

**驗收**　背景執行中不提前通知；成功後流程與表單均已完成，申請人、實際發起人各收到一次通知，同一人不重複。背景失敗時不發成功通知。

## 第二輪核心功能檢查

| 程式 | 查核內容 |
|---|---|
| FM_PROG005D0001 表單設計 | Form.io 元件變更、切換設計與試跑、重設、版本切換、草稿及發布內容、客製腳本與 Data Action 回呼 |
| FM_PROG004D0001 BPMN 設計 | XML 載入及輸出、節點表單和政策、候選人預覽、核決條件、層級模式、發布前儲存及版本檢查 |
| FM_PROG006D0002 Data Action | 草稿與發布、綁定版本、請求與回應欄位、查詢成功但回填失敗 |
| 組織與層級 | 主要與兼任任職、指定主管、本部門及上層主管、主管職稱與層級順序、精確層級、向上尋找及逐級簽核 |
| 簽核派送 | 條件命中、多人順序、自簽與重複簽核過濾、單人及依序派送 |

尚待實測：跨部門兼任者實際起單、不同金額邊界、跨版本表單、完整瀏覽器操作及多帳號待辦。組織規格第 65 行明訂 INITIATOR_ORG_HEAD 取主要任職，不能僅因表單另選兼任部門就判定選錯主管。

### NEW-007　核決權限設定逐級簽核，卻可能只簽第一位主管　【暫緩修正】

**特定配置已重現｜暫緩。** 核決權限內的逐級模式漏做依序派送檢查。若日後修正，對照直接設定與權限內設定，保留 EXACT 直接指定層級的行為。

**模擬情境，A01 目前未採用此組合。** 員工 → 課長 → 經理。設計者在「核決權限」設定逐級簽到經理，節點保留預設「單一簽核人」。用能命中規則的資料發布並起單，讓課長核准，觀察經理是否有待辦。

**判讀**　直接選「指定層級主管」時，發布會要求依序簽核。同樣設定放在核決權限內時，發布檢查只看到外層權限。即使候選人包含課長和經理，單人派送也只取第一位，可能在課長核准後直接過關。

**依據**　[核決設定](frontend-v-nx/pages/fm_prog004d0001/components/ApprovalAuthorityPanel.vue#L267)、[發布檢查](backend/app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L1722)、[層級解析](backend/app/src/main/java/org/qifu/fm/domain/resolver/FmAssignmentResolverService.java#L221)、[單人派送](backend/app/src/main/java/org/qifu/fm/flowable/FmTaskAssignmentListener.java#L405)。

**驗收**　直接設定與透過核決權限設定逐級簽核，都要在發布前攔下不相容的派送方式。改為依序簽核後，課長、經理依次收到待辦，經理核准後才過關。

### NEW-008　同時命中兩條核決規則，第二條找不到主管時仍可能過關　【暫緩修正】

**特定配置已重現｜暫緩。** 已確認合併候選人時可能略過單條失敗。處理前確認命中規則是否必簽及備援政策，不可把「符合後停止」改成累加簽核。

**模擬情境，A01 目前未採用此組合。** 設定依序簽核，第一條指定有效的採購承辦人，「符合後停止」選否。第二條要求超額案件由處長核決，選精確層級。先以主管鏈完整的人測試發布，再由主管鏈缺少處長的另一部門員工送出超額單。

**判讀**　第二條已命中但解析不到人，程式仍保留第一條的人，只要合併清單非空就回報成功。可能只經承辦人核准就離開此關。這與第一條已設定「符合後停止」的正常情況不同。

**依據**　[核決規則合併](backend/app/src/main/java/org/qifu/fm/domain/resolver/FmAssignmentResolverService.java#L185) 第 185–211 行只取各條候選人，未處理單條失敗結果。第 410 行附近明確回報找不到層級。[README](README.md#L87) 要求必要簽核找不到人時留下指派異常。

**驗收**　找不到必要主管時須明示缺少哪一關並阻止少簽。補齊主管後兩人依序簽核；未達金額門檻的單仍只需第一人。

### NEW-009　Data Action 回填失敗仍顯示成功，舊單價留在表單　【暫緩修正】

**特定配置已重現｜暫緩。** useFormioDataActionBridge.ts 的回填失敗分支仍會執行成功回呼。驗證失敗時離開 RUNNING、不觸發成功回呼，正常回填仍只通知一次。範圍限 UI 綁定。

**重現**　表單已有單價 100，查詢另一品項，回應成功但缺少綁定的 unitPrice 欄位。用 Node 執行 useFormDataAction 和 useFormioDataActionBridge 的實際函式，模擬表單、HTTP 回應及通知。

**結果**　單價仍是 100，狀態停在 RUNNING。先出現警告，接著呼叫 onDataActionSuccess 並顯示成功。使用者可能沿用上一品項的單價，客製腳本也可能繼續計算。

**依據**　[回填檢查](frontend-v-nx/composables/useFormDataAction.ts#L151) 偵測缺漏後拋錯，[事件處理](frontend-v-nx/composables/useFormioDataActionBridge.ts#L140) 捕捉錯誤後繼續執行成功分支。

**驗收**　顯示回填失敗，結束執行中狀態，不執行成功腳本或顯示成功。完整回應仍正常更新單價。

### NEW-010　表單設計器按「重設試跑」後，舊資料又被帶回

**2026-12-20 已修正，回歸通過。** 重設時清空試跑資料並跳過讀取舊元件，一般重繪仍保留輸入。[前端回歸測試](frontend-v-nx/tests/form-designer-preview.test.mjs) 編譯實際 Vue 元件並模擬 Form.io。修正前兩項均重現舊值 777；修正後有預設值時恢復 50、無預設值時清空，正常切換設計與試跑仍保留輸入。前端 Node 測試共 30 項通過。

**重現與結果**　試跑輸入金額 777 後重設。以 Node 執行設計器的 resetPreview 和 renderDesigner，模擬 Form.io 建立空白表單，結果金額仍為 777。會干擾預設值及必填欄位測試。未發現這個操作會改寫正式單據。

**原因**　修正前，[重繪函式](frontend-v-nx/pages/fm_prog005d0001/components/FormDesigner.vue#L247) 在清空後重新擷取舊畫面的資料，覆蓋新表單預設值。

**驗收**　重設後僅保留設計預設值。跨版本切換未納入本次修正或驗證。

### NEW-011　修改 Data Action 後直接發布，可能發布舊草稿並丟失畫面修改　【暫緩修正】

**重現**　先儲存一份可發布的查詢，再修改查詢條件，不另按儲存就按發布。確認訊息只說發布後 SQL 鎖定。

**判讀**　用 Node 執行前端發布函式並模擬伺服器，確認只送出主檔識別碼，成功後會套用回傳資料。後端讀取已儲存的草稿及步驟，未收到畫面修改。另有兩人先後編輯時發布了別人後存版本的可能，尚未實測。

**依據**　[發布按鈕與函式](frontend-v-nx/pages/fm_prog006d0002/components/DataActionForm.vue#L261) 第 125、261、743 行，[後端發布](backend/app/src/main/java/org/qifu/fm/logic/impl/FmDataActionLogicServiceImpl.java#L150)。

**驗收**　有未儲存修改時阻止發布並保留輸入，或先完成儲存再發布使用者確認的那一版。

### NEW-012　BPMN 切換流程版本後仍顯示前一版的候選人　【暫緩修正】

**重現**　在舊版預覽看到甲，切換至已改派乙的新版，尚未重新按預覽時查看候選人表格。

**判讀**　版本切換會清除節點選取，沒有清除候選人。預覽結果也沒有標明來源版本，容易誤讀。這是預覽顯示問題，不能據此推論正式派送錯誤。畫面已有「先儲存再預覽」提示，此處針對兩個已儲存版本。

**依據**　[開啟版本](frontend-v-nx/pages/fm_prog004d0001/components/ProcessDesignerForm.vue#L709) 與[寫入預覽](frontend-v-nx/pages/fm_prog004d0001/components/ProcessDesignerForm.vue#L1166)。結果只在成功查詢後替換，表格於第 2262 行依結果是否非空顯示。

**驗收**　換版時立即清除舊結果，重新預覽只顯示當前版本候選人。

## 第三輪　從起單到結案的交叉檢查

本輪補查角色交接、金額邊界、主管缺位、附件和歷程等單看一個畫面難以發現的問題。沿用原編號，沒有將同一缺陷在不同程式出現的症狀重複計數。

### 優先複核結果

以本機編譯的 Java 類別執行實際選人、條件判斷、層級發布檢查與派送方法。模擬任職、帳號、服務查詢和 Flowable 任務，未連公司資料庫。測試金額條件為大於或等於 100,000。下表以「承辦」代表第一條固定人員，「處長」代表第二條必要層級。

| 核決設定 | 99,999 | 100,000 | 100,001 |
|---|---|---|---|
| 兩條規則，任職鏈缺處長 | 承辦 | 只有承辦，仍判成功 | 只有承辦，仍判成功 |
| 相同規則，補齊處長 | 承辦 | 承辦、處長 | 承辦、處長 |
| 只設滿額逐級簽到處長 | 無規則命中 | 課長、處長 | 課長、處長 |

- **NEW-008 已在選人方法重現**。缺位和金額未達門檻得到相同的成功結果。測試使用真實的條件判斷與候選人合併程式。驗收時還要確認異常能在營運畫面被處理。
- **NEW-007 已在發布檢查與派送方法重現**。金額 100,000，核決權限內的逐級規則通過單人模式的層級檢查，兩位候選人只指派課長。改成直接設定相同逐級規則，該檢查會阻止單人模式。尚未進行完整發布及 Flowable 結案。
- **NEW-009 至 011** 為第二輪前端函式模擬。**NEW-013、017** 本輪用隔離資料驗證部分路徑。其餘項目為程式路徑判讀，沒有宣稱在現場重現。

### NEW-013　明細列有附件，主管未修改表單也可能無法核准　【暫緩修正】

**特定配置已重現｜暫緩。** 待辦頁重建明細附件會額外寫入最外層。修正時保留每列路徑及附件順序，測試兩列同名附件及一般外層附件，不放寬後端唯讀限制。

**操作**　兩列明細各附一份證明，欄位為 items[].proof。送給只有讀取權限的主管，直接按核准。

**重現結果**　用 Node 執行待辦頁原有的載入及送出函式，輸入兩列各自的 F1、F2。輸出除了原本的兩列，又多出表單最外層的 proof，內容為 F1、F2。將這兩份資料交給實際 Java 欄位檢查方法，預設 READ 時收到 proof 不允許修改的錯誤。尚未包含瀏覽器元件處理。

**依據**　[起單附件](frontend-v-nx/composables/useRuntimeAttachments.ts#L87) 依列保存，[待辦頁](frontend-v-nx/pages/tasks/%5Bid%5D.vue#L145) 第 145–183 行只按最外層欄名重建。[欄位檢查](backend/app/src/main/java/org/qifu/fm/domain/runtime/FmTaskFieldPolicyValidator.java#L30) 會比對新增的欄位。

**驗收**　每列只顯示自己的檔案，唯讀核准不新增最外層欄位，不誤報修改。

### NEW-014　退回要求補附件時，申請人缺少新增或替換正式附件的完整操作　【暫緩修正】

**操作**　申請時漏附報價單，主管退回要求補件。補件節點將報價單開放編輯，申請人要上傳新檔並重新送出。

**判讀**　起單有暫存上傳和正式綁定。待辦頁僅提供既有附件清單與下載，送出時從既有清單重建附件編號。補件後端只更新表單內容，未接入新附件綁定。即使表單元件可選檔，仍缺乏把新檔交給下一關的完整路徑。屬規格功能缺口。

**依據**　[附件規格](backend/doc/22-附件上傳與儲存規格.md#L5)、[待辦送出](frontend-v-nx/pages/tasks/%5Bid%5D.vue#L442)、[補件更新](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L727)。

**驗收**　可在可編輯欄位補上新檔，重送後下一關能下載正確檔案；唯讀欄位不可替換。

### NEW-015　一般轉派可能把單交回給禁止自簽的申請人，或讓一人承接兩張會簽待辦　【暫緩修正】

**操作**　甲申請，乙簽核。節點允許轉派但禁止自簽，乙轉給甲。另測全員會簽，乙、丙各一張待辦，乙將自己的轉給仍有同關待辦的丙。

**判讀**　轉派選單排除目前操作者，但未排除申請人或另一位現任會簽人。一般轉派直接更換處理人，原始指派的自簽檢查只在建立待辦時執行。核准時也未重新比對此限制。管理員改派已有兩項檢查。這兩種轉派可能讓申請人自行核決，或同一人完成原本兩人的責任。

**依據**　[一般轉派](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L376) 第 376–430、686–725 行、[建立時派送](backend/app/src/main/java/org/qifu/fm/logic/impl/FmProcessDefLogicServiceImpl.java#L590)、[管理員改派](backend/app/src/main/java/org/qifu/fm/logic/impl/FmIncidentOperationsLogicServiceImpl.java#L512)。

**驗收**　禁止自簽時不可轉給申請人，同一會簽節點不可轉給已有同關待辦者。其他有效同仁仍可承接，明確允許自簽的節點維持原政策。

### NEW-016　一般簽核人在「我的流程紀錄」看得到已簽案件，按查看卻被拒絕　【暫緩修正】

**操作**　主管核准同仁送來的申請，主管既非申請人也非代送人。進「我簽核的」找到該單，點查看。

**判讀**　[流程紀錄清單](frontend-v-nx/pages/fm_prog007d0004/index.vue#L222) 連到[申請明細](frontend-v-nx/pages/requests/%5Bid%5D.vue#L151)，使用只接受申請人或實際發起人的 [mine/load](backend/app/src/main/java/org/qifu/fm/logic/impl/FmRequestTrackingLogicServiceImpl.java#L173)。[歷程服務](backend/app/src/main/java/org/qifu/fm/logic/impl/FmUserProcessHistoryLogicServiceImpl.java#L97) 的明細也轉呼叫同一方法。舊 BUG-024 紀錄所稱獨立入口與現行路徑不符。

**驗收**　依 [README 第 19A 節](README.md#L731) 核實本人曾參與後，可從流程紀錄查看唯讀明細、歷程及允許查看的附件。[附件清單](backend/app/src/main/java/org/qifu/fm/domain/attachment/FmAttachmentDownloadService.java#L207) 也須一併驗證。「我的申請」維持原權限，不擴大其他人的查閱範圍。

### NEW-017　「我的流程紀錄」按處理日期及結果查詢，會列出當天沒核准的案件

**2026-12-20 已修正，回歸通過。** FmProcessInstanceMapper.xml 的清單與總數共用同一筆本人動作的結果及日期條件。新增 FmProcessInstanceMapperXmlTest.historyFiltersMustMatchOneActionByTheCurrentUser，以 MyBatis 和 H2（MariaDB 模式）重現 12 月 5 日誤回 1 筆，修正後為 0 筆。涵蓋僅日期、僅結果、組合篩選、他人動作及無篩選的申請人查詢。Mapper 與歷程服務共 4 項測試通過。未部署或以現場 MariaDB 跑單。

**重現結果**　同一主管 12 月 1 日退回、12 月 10 日核准同一張單。查本人核准紀錄，指定 1 日、5 日或 10 日，三次都查到一筆。只有 10 日應該出現。

**依據**　[歷程查詢](backend/app/src/main/resources/org/qifu/fm/mapper/FmProcessInstanceMapper.xml#L324) 分別尋找符合結果、起日、迄日的動作。不同筆動作可以分別滿足三個條件。已取出 Mapper 的條件片段，展開共用條件並轉換參數，在記憶體 SQLite 驗證，未執行完整 MariaDB 分頁查詢。

**驗收**　處理結果和日期範圍須由同一筆本人動作滿足，清單及總筆數一致。

<a id="new-018"></a>

### NEW-018　平行加簽結束後轉派，接手者可能打不開待辦　【暫緩修正】

**操作**　甲發起平行加簽，乙、丙回覆完畢後，甲將原待辦轉給未參加本批加簽的丁。丁從待辦清單開啟該單。另測加簽取消後再轉派。

**判讀**　平行加簽結束後已解鎖，可以轉派。待辦載入卻仍自動讀取最近一次加簽明細。該明細只允許發起人或成員讀取，丁無權讀取，例外會中止整張待辦載入。這與 NEW-003 的循序加簽回錯人是不同路徑。

**依據**　[待辦載入](backend/app/src/main/java/org/qifu/fm/logic/impl/FmTaskRuntimeLogicServiceImpl.java#L274)、[最近批次查詢](backend/app/src/main/resources/org/qifu/fm/mapper/FmTaskParallelAddSignMapper.xml#L177)、[批次檢視資格](backend/app/src/main/java/org/qifu/fm/logic/impl/FmParallelAddSignRuntimeLogicServiceImpl.java#L135)。

**驗收**　合法接手人可正常開啟及處理工作，歷次加簽意見依權限顯示。仍在等待成員回覆的工作繼續禁止轉派。

### 其他補查及驗證邊界

| 範圍 | 本輪查看的路徑 | 尚待整合驗證 |
|---|---|---|
| 組織、群組及代理 | 部門移動與循環、任職時間重疊、主管有效期、群組版本引用、代理範圍與組織健檢 | 真實組織異動前後的在途單及舊快照 |
| 代送及起單 | 申請人、代送人、所選任職、起單資格與補件責任；外部拋單的版本、重送及表單檢查 | 多重任職、跨部門代送及外部重送 |
| 表單及流程設計 | 客製腳本前後驗證、明細權限、附件、流程版本匯入匯出、Groovy 預覽 | 實際 Form.io 輸入、發布及舊版單據 |
| 簽核與營運 | 會簽、加簽取消及解鎖、轉派、管理員改派、指派異常重試、終止、Groovy 重試與重算 | 多人同時操作、背景工作與實際引擎交易 |
| 追蹤與通知 | 處理紀錄、附件下載資格、報表狀態、目前受派人與候選人的到期提醒 | 信箱投遞、實際報表筆數與跨日結果 |

前端既有 Node 測試 28 項通過。無頭 Edge 的 Groovy 預覽 11 項檢查通過。流程版本測試兩次均回報 7 項檢查成功，包含匯入失敗保留原內容及復原／重做。兩次均在清理 Edge 暫存目錄時因 lockfile 被占用而以錯誤結束，沒有計為整支測試通過。

本輪未修改業務程式、資料庫或已發布流程。尚未用公司帳號執行完整請假、請購、採購、驗收及名片申請流程；也未實際寄信、呼叫外部拋單或 AI 服務。上述範圍沒有標為驗收完成。
