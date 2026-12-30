# FlowMint

> Open-source workflows, approvals made simple. 讓每一次簽核，都流暢有跡。

FlowMint 是開源的企業電子表單與簽核系統。員工可以線上填單、附上文件、追蹤進度。主管從工作台審核待辦，流程管理員則能用視覺化設計器設定表單、簽核順序與分流條件。

**畫面導覽**　[申請中心](#送出第一張請購單) · [請購填單](#requisition-items) · [工作台與簽核](#approval-tour) · [流程進度](#progress-tour) · [組織樹](#org-tour) · [表單設計](#form-preview) · [BPMN 設計](#business-card-flow) · [Data Action](#action-tour) · [營運報表](#report-tour)

| 我想做什麼 | 從哪裡開始 |
|---|---|
| 送出申請、簽核或查進度 | [跟著請購單操作](#送出第一張請購單) |
| 建立公司的表單與流程 | [設計簽核流程](#設計簽核流程) · [請假申請範例](README-usage.md#leave-example) |
| 在本機架設 FlowMint | [安裝與啟動](#安裝與啟動) |
| 查詢設定或排除問題 | [操作手冊](README-usage.md) · [常見問題排除](README-usage.md#常見問題排除) · [功能參考](README-features.md) |

## 送出第一張請購單

以下使用已設定好的請購流程示範。登入公司提供的 FlowMint 網站後，從工作台進入「申請中心」。可選的流程和簽核動作會依公司設定及帳號權限而異。

### 1. 選擇申請項目

在「採購」分類選擇「請購單」，也可以直接搜尋流程名稱。若找不到流程，請先確認目前登入的租戶，再請管理員檢查流程是否已發布，以及你的帳號是否有權發起申請。

[![申請中心的採購與行政申請分類](backend/doc/pic/application-center.png)](backend/doc/pic/application-center.png)

<a id="requisition-items"></a>

### 2. 填寫明細並送出

輸入用途、品項、數量與單價，依需要附上報價單。這張範例表單會自動試算金額。兩筆品項未稅合計 950 元，加上 5% 稅額後共 997.50 元。核對金額與附件後送出。

[![請購單的品項明細與含稅總額](backend/doc/pic/requisition-items.png)](backend/doc/pic/requisition-items.png)

<a id="approval-tour"></a>

### 3. 主管處理待辦

主管登入後，在工作台的「我的待辦」開啟請購單。

[![工作台上的請購待辦、通知與申請入口](backend/doc/pic/workspace.png)](backend/doc/pic/workspace.png)

核對需求與預算，選擇核准、退回或駁回，填寫簽核意見並確認送出。

[![部門主管審核請購單並填寫意見](backend/doc/pic/task-approval.png)](backend/doc/pic/task-approval.png)

<a id="progress-tour"></a>

### 4. 申請人追蹤進度

從「我的申請」開啟單據，查看目前關卡、簽核人與歷次意見。下圖中，主管與總務已完成審查，藍色節點表示單據正在等採購部進行商務審查。

[![請購流程中的已完成關卡與目前關卡](backend/doc/pic/process-progress.png)](backend/doc/pic/process-progress.png)

## 設計簽核流程

以公司名片申請為例，員工填寫名片資料後，由部門主管審核，再進入校稿。流程管理員可以依下列順序設定。第一次操作也可以跟著[請假申請範例](README-usage.md#leave-example)，先做出一條只需主管核准的流程。

<a id="org-tour"></a>

### 1. 建立組織與主管關係

先在組織樹建立公司與部門，再設定員工任職、部門主管和帳號權限。這樣，流程選用「申請人部門主管」時，系統就能依申請人的任職資料找到簽核人。

[![組織樹展開公司、部門與下屬單位](backend/doc/pic/organization-tree.png)](backend/doc/pic/organization-tree.png)

<a id="form-preview"></a>

<a id="requisition-items"></a>

### 2. 設計申請表單

從左側工具箱拖曳元件到表單畫布，安排姓名、職稱與聯絡資料等欄位。預覽並試填，確認必填欄位與版面後發布表單版本。

[![Form.io 表單設計器中的公司名片申請單](backend/doc/pic/form-preview.png)](backend/doc/pic/form-preview.png)

<a id="business-card-flow"></a>

<a id="approval-tour"></a>

### 3. 設定簽核順序

在 BPMN 設計器串接主管審核與校稿關卡。選取節點後，在右側設定簽核人、綁定已發布的表單，並指定這一關可以修改哪些欄位。

[![BPMN 設計器選取部門主管審核節點，右側顯示節點設定](backend/doc/pic/business-card-flow.png)](backend/doc/pic/business-card-flow.png)

發布前，選一位申請人預覽簽核人，確認系統找到正確的主管。發布後，再分別用申請人和主管帳號試辦一張單，檢查待辦與流程進度。

<a id="action-tour"></a>

## 串接既有資料

如果表單需要查詢公司現有的組織資料，管理員可以在 Data Action 設計器設定資料來源、查詢條件與回傳欄位。下圖示範查詢組織路徑。先預覽查詢結果，再發布版本並綁定表單。

[![Data Action 設計器中的組織路徑查詢與結果設定](backend/doc/pic/data-action.png)](backend/doc/pic/data-action.png)

<a id="report-tour"></a>

## 查看營運報表

管理員可以在營運報表查看一段期間內的起單量、完成率與平均耗時。下圖以請購流程為例，顯示當日送出與完成的單據數量。

[![請購流程的起單量、完成量、完成率與平均耗時](backend/doc/pic/operations-report.png)](backend/doc/pic/operations-report.png)

## 安裝與啟動

本機開發環境建議使用 JDK 21、Maven 3.9+、Node.js 20+、npm 與 MariaDB 10.11+。

1. 依照[安裝指南](README-setup.md#快速開始)建立空資料庫、匯入完整 Schema，設定帳號、租戶及角色。
2. 設定資料庫連線與前端 API 位址，依序啟動後端和前端。
3. 開啟[本機登入頁](http://127.0.0.1:8077/login)，使用已配置租戶與角色的帳號登入。

正式部署前，請閱讀[建置方式](README-setup.md#production-build)與[驗收及使用限制](README-setup.md#驗收與使用限制)，並用實際角色驗證公司流程。Groovy 腳本會在後端主程序執行，僅限可信任的管理人員配置。

## 延伸閱讀

- [功能參考與文件索引](README-features.md#文件索引)提供表單、流程、權限及系統整合的詳細規格。
- [使用 Codex 建立表單、流程與資料動作](backend/doc/39-使用Codex建立表單流程與資料動作.md)示範如何從需求描述建立應用。
- [開發進度](backend/doc/18-開發進度.md)與[測試紀錄](backend/doc/40-簽核流程實測與回歸測試紀錄.md)供開發與導入團隊查閱。

## 關於專案

FlowMint 的產品需求、企業流程、領域模型與驗證由人員主導，應用程式碼由 AI 編程代理完成。

## License

使用、修改或散布前，請閱讀 [LICENSE](LICENSE)。
