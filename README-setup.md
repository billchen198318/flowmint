# FlowMint 安裝與部署

[FlowMint 首頁](README.md) · [操作手冊](README-usage.md) · [功能參考](README-features.md) · [安裝與部署](README-setup.md)

[環境需求](#環境需求) · [快速開始](#快速開始) · [Production Build](#production-build) · [驗收與使用限制](#驗收與使用限制)

## 技術架構

| 層級 | 技術 |
|---|---|
| Backend Runtime | Java 21、Spring Boot 4.1 |
| Workflow Engine | Flowable 8.0 |
| Persistence | MyBatis、HikariCP |
| Database | MariaDB |
| Security | Spring Security、JWT、HttpOnly Cookie、CSRF |
| Mail | Spring Mail、Mail Helper Outbox |
| API Documentation | SpringDoc OpenAPI |
| Frontend | Nuxt 3、Vue 3、TypeScript、Pinia |
| UI | Bootstrap 5、Bootstrap Icons |
| Form／BPMN | Form.io、bpmn-js |
| Reporting UI | ECharts／Vue ECharts（依頁面需要） |

## Repository 結構

```text
flowmint/
├─ backend/
│  ├─ base/                    # 基礎模型、Mapper、Service 與共用元件
│  ├─ core/                    # 帳號、角色、Program、Mail 等標準核心
│  ├─ app/                     # FlowMint API、Logic、Runtime、Flowable 與排程
│  └─ doc/                     # 規格、進度、Schema 與部署 SQL
├─ frontend-v-nx/
│  ├─ pages/                   # Nuxt 頁面
│  ├─ components/              # 共用 UI 元件
│  ├─ composables/             # API、Form Runtime 等 composables
│  ├─ middleware/              # 登入與路由保護
│  ├─ store/                   # Pinia store
│  └─ public/                  # 靜態資源
├─ k3s-init/                   # K3s 初始化資源
├─ k3s-project/                # K3s 專案部署資源
├─ README-backend.md           # 後端補充說明
├─ README-frontend.md          # 前端補充說明
├─ README.md                   # 專案首頁
├─ README-usage.md             # 操作手冊
├─ README-features.md          # 功能參考
└─ README-setup.md             # 安裝與部署
```

## 環境需求

開發環境建議準備：

- JDK 21
- Maven 3.9+
- Node.js 20+ 與 npm
- MariaDB 10.11+（或與目前 Schema 相容版本）
- 可選：SMTP Server（若要驗證 Email 實際寄送）

預設服務位址：

| 服務 | 預設位址 |
|---|---|
| Frontend | `http://127.0.0.1:8077` |
| Backend | `http://127.0.0.1:8088` |
| API Base URL | `http://127.0.0.1:8088/api` |
| MariaDB | `localhost:3306/flowmint` |

## 快速開始

### 1. 建立資料庫

這一節只說明新環境初始化。若要連線查詢、備份、還原或異動既有 MariaDB，請先完整閱讀 [MariaDB 操作規範](backend/doc/21-MariaDB操作規範.md)；正式資料不得直接以 README 範例取代備份、唯讀確認及變更核准程序。

建立 UTF-8 MariaDB database：

```sql
CREATE DATABASE flowmint
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;
```

將完整 Schema 匯入空資料庫。先切換至 repository 根目錄；若 MariaDB／MySQL Client 的 `mysql`
命令已加入 `PATH`，在 Command Prompt（`cmd.exe`）執行：

```batch
cd C:\home\flowmint
mysql flowmint -h 127.0.0.1 -P 3306 -u root -p < backend/doc/flowmint.sql
```

執行後會顯示 `Enter password:`，此時再輸入資料庫密碼；不要將密碼直接寫在命令列，以免留在 shell
history 或程序清單。上述 `<` 是 Command Prompt 的輸入重導向語法，不要直接貼到 PowerShell。若安裝版本
只提供 `mariadb` 命令，將上例的 `mysql` 換成 `mariadb` 即可。若 CLI 未加入 `PATH`，再改用實際安裝位置的完整路徑。

只有本機伺服器未配置 SSL、且 CLI 因 SSL 協商失敗時才加入 `--skip-ssl`；正式或遠端資料庫應依環境配置
TLS，不應預設停用 SSL。

`flowmint.sql` 包含帳號權限、Flowable 與 FlowMint 所需資料結構。請先備份既有資料庫；不要對已有正式資料的環境直接重建。

### 2. Program 與角色配置

Program 基準資料已統一包含在 `backend/doc/flowmint.sql`，repository 不再保留個別
`FM_PROG*-register.sql`。完整匯入後會建立 FlowMint 主檔、設計器、營運、AI Provider、
外部 API Client 管理及 API 說明頁所需 Program。

Program 註冊不等於完整的角色授權。現行 `flowmint.sql` 已包含部分基準角色權限，
例如 `COMMON01`、`BPM_ADMIN` 對「我的流程紀錄」的 VIEW／CONTROLLER 權限；
完整匯入會一併帶入這些資料。部署時須先審核種子權限，並透過系統權限管理確認
Query／Create／Edit／Deactivate／高風險操作權限符合該環境的角色配置。

### 3. 設定後端

主要設定檔：

- `backend/app/src/main/resources/application.properties`
- `backend/app/src/main/resources/db1-config.properties`

至少確認：

```properties
server.port=8088
db1.datasource.jdbcUrl=jdbc:mariadb://localhost/flowmint
db1.datasource.username=your_user
db1.datasource.password=your_password_or_ENC_value
```

正式環境請使用環境變數提供加密金鑰：

```powershell
$env:JASYPT_ENCRYPTOR_PASSWORD = "replace-with-strong-secret"
$env:FM_DATASOURCE_ENCRYPTION_KEY = "replace-with-valid-base64-key"
$env:FM_AI_ENCRYPTION_KEY = "replace-with-valid-base64-key"
$env:FM_EXTERNAL_API_KEY_PEPPER = "replace-with-valid-base64-pepper"
$env:FM_DATA_ACTION_RATE_LIMIT_PER_MINUTE = "60"
```

各項設定用途如下：

| 環境變數／property | 用途 | 格式與注意事項 |
|---|---|---|
| `JASYPT_ENCRYPTOR_PASSWORD`／`jasypt.encryptor.password` | 解密 properties 中以 `ENC(...)` 保存的值，例如 `db1.datasource.password` | 一般高強度字串，不是 Base64 AES key。更換後，既有 `ENC(...)` 必須用新密碼重新加密，否則後端無法連線資料庫。 |
| `FM_DATASOURCE_ENCRYPTION_KEY`／`fm.datasource.encryption-key` | 以 AES-GCM 加解密「DataSource Pool」內保存的外部資料庫密碼 | Base64 編碼的 16、24 或 32 bytes AES key；正式環境建議 32 bytes。遺失或直接更換後，既有 DataSource Pool 密碼將無法解密。 |
| `FM_AI_ENCRYPTION_KEY`／`fm.ai.encryption-key` | 以 AES-GCM 加解密 AI Provider API Key | Base64 編碼的 16、24 或 32 bytes AES key；應與 DataSource key 分開產生。遺失或直接更換後，既有 AI Provider Key 將無法解密。 |
| `FM_EXTERNAL_API_KEY_PEPPER`／`fm.external-api.key-pepper` | 使用 HMAC-SHA-256 雜湊外部 API Client Key，驗證呼叫者送入的 Key | Base64 編碼且解碼後至少 32 bytes。這不是可逆加密 key；更換後，先前簽發的所有外部 API Key 都會驗證失敗，必須重新簽發。 |
| `FM_DATA_ACTION_RATE_LIMIT_PER_MINUTE`／`fm.data-action.rate-limit-per-minute` | Data Action 未個別設定限制時，每個 Tenant、Action、登入帳號每分鐘允許的預設呼叫次數 | 正整數，預設 `60`，小於 `1` 時程式會採用 `1`。個別 Data Action 的設定可覆蓋此預設值。 |

三個 Base64 key／pepper 必須分別以密碼學安全的亂數產生，不要共用。PowerShell 可執行下列片段；每執行一次會輸出一組獨立的 32-byte Base64 值：

```powershell
$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
[Convert]::ToBase64String($bytes)
$rng.Dispose()
```

將此片段分別執行三次，配置給 `FM_DATASOURCE_ENCRYPTION_KEY`、`FM_AI_ENCRYPTION_KEY` 與
`FM_EXTERNAL_API_KEY_PEPPER`。請將 Jasypt 密碼及這三個值保存於部署平台 Secret／密碼保管系統並備份；不要提交到
Git，也不要直接以新值覆蓋已存有加密資料的正式環境。金鑰輪替必須先解密既有資料、以新 key 重新加密，再切換設定。

Repository 內的 fallback 值只供本機開發，包含重複使用的示範 Base64 key。請勿沿用 repository 中的開發預設
密碼、Mail Server、Jasypt 密碼或任何加密金鑰至正式環境。

#### Mail Server／SMTP 設定

**本機 A01 通知驗收**　此環境未配置可用的 SMTP Server。只驗證站內通知與郵件佇列（Outbox）是否依規則建立。外部郵件投遞不列入驗收，因未配置 SMTP 而產生的連線逾時或投遞失敗不列為 BUG 或待測項目。

Email 通知不是啟動系統的必要條件；未配置 SMTP 時仍可使用站內通知。若要寄送 Email，請在
`backend/app/src/main/resources/application.properties` 配置 Spring Mail，並依郵件伺服器選擇下列方式。

內部免驗證 SMTP（僅適用於可信任內網及已限制 relay 來源的伺服器）：

```properties
spring.mail.host=192.168.1.251
spring.mail.port=25
spring.mail.properties.mail.smtp.auth=false
spring.mail.properties.mail.smtp.starttls.enable=false
spring.mail.properties.mail.smtp.starttls.required=false
spring.mail.properties.mail.smtp.connectiontimeout=10000
spring.mail.properties.mail.smtp.timeout=10000
spring.mail.properties.mail.smtp.writetimeout=10000
```

需要帳號密碼及 STARTTLS 的 SMTP：

```properties
spring.mail.host=${SMTP_HOST}
spring.mail.port=${SMTP_PORT:587}
spring.mail.username=${SMTP_USERNAME}
spring.mail.password=${SMTP_PASSWORD}
spring.mail.properties.mail.smtp.auth=true
spring.mail.properties.mail.smtp.starttls.enable=true
spring.mail.properties.mail.smtp.starttls.required=true
spring.mail.properties.mail.smtp.connectiontimeout=10000
spring.mail.properties.mail.smtp.timeout=10000
spring.mail.properties.mail.smtp.writetimeout=10000
spring.mail.properties.mail.smtp.debug=false
```

Windows PowerShell 啟動後端前可設定：

```powershell
$env:SMTP_HOST = "smtp.example.com"
$env:SMTP_PORT = "587"
$env:SMTP_USERNAME = "flowmint@example.com"
$env:SMTP_PASSWORD = "replace-with-smtp-password-or-app-password"
```

此外必須確認資料庫的系統代碼設定：

- `CNF/CNF_CONF001` 的 `PARAM1`：預設寄件人 Email，例如 `flowmint@example.com`。外部 SMTP 通常要求寄件人等於驗證帳號，或屬於該帳號獲准代寄的網域。
- `CNF/CNF_CONF002` 的 `PARAM1`：設為 `Y` 才會啟用寄信排程；設為其他值時只保留 Outbox／站內通知，不會呼叫 SMTP Server。

Repository 內預設的 `192.168.1.251`、`root`、`password123` 與 `root@localhost` 只是假設內部 Mail
Server 的開發值，不是可直接使用的正式設定。正式環境不要將 SMTP 密碼提交到 Git，應以環境變數或部署平台的
Secret 提供，並將 SMTP debug 關閉。

目前寄信實作使用帳號密碼式 Spring Mail／SMTP，支援一般 SMTP AUTH 與 STARTTLS，但沒有實作 OAuth2
SMTP 登入。若 Gmail、Microsoft 365 或其他外部服務停用基本 SMTP AUTH，必須使用服務商允許的 App
Password／SMTP Relay，或另行擴充 OAuth2；不能只填一般登入密碼。實際使用外部服務前，也要確認寄件人授權、
TLS、網路出口、防火牆與服務商 relay 政策。

### 4. 編譯與啟動後端

```powershell
cd C:\home\flowmint\backend
mvn -pl app -am clean install -DskipTests
mvn -pl app spring-boot:run
```

也可以從 IDE 執行：

```text
org.qifu.Application
```

後端預設啟動於 `http://127.0.0.1:8088`。

### 5. 設定前端

在 `frontend-v-nx/.env` 設定：

```dotenv
PORT=8077
VITE_API_URL="http://127.0.0.1:8088/api"
VITE_CK_HEAD_NAME="QIFU4VNX"
VITE_FETCH_TIMEOUT=14000
VITE_DEFAULT_ROW=10
VITE_SUCCESS_FLAG="Y"
```

Cookie prefix 必須與後端設定一致。

後端 `backend/app/src/main/resources/appConfig.properties` 的 `page.allowedOrigin` 必須包含瀏覽器實際開啟的
前端 Origin，否則登入、Cookie／CSRF 或一般 API 請求會被瀏覽器的 CORS 政策擋下。預設本機設定為：

```properties
page.allowedOrigin=http://127.0.0.1:8077,https://127.0.0.1:8077
```

Origin 只包含 `scheme://host:port`，不可加 `/login`、`/api` 或其他 path。`localhost` 與 `127.0.0.1`、HTTP
與 HTTPS、不同 port 都是不同 Origin；例如前端由 `http://localhost:8077` 開啟時，必須另外加入：

```properties
page.allowedOrigin=http://127.0.0.1:8077,http://localhost:8077
```

多個 Origin 以半形逗號分隔。此系統允許跨域請求攜帶 Cookie（credentials），正式環境應列出確切的前端
Origin，不要使用廣泛 wildcard。`VITE_API_URL` 設定的是前端要呼叫的後端 API 位址；`page.allowedOrigin`
設定的是後端允許哪些前端網頁來源呼叫，兩者方向不同但必須依同一套部署網址配合設定。若前後端由反向代理
提供相同 Origin，瀏覽器不會產生跨域請求，但仍建議保留實際正式前端 Origin 以避免部署切換後失效。

本機開發可修改 `appConfig.properties`。正式環境請由 Windows Service、Docker、Kubernetes 或其他部署平台集中
注入 `PAGE_ALLOWEDORIGIN`，不要讓操作人員在每次 `java -jar` 時手工附加 `--page.allowedOrigin`。同一份 JAR
應可部署至 DEV／UAT／Production，各環境差異由受版控與審核的部署設定管理。

### 6. 安裝與啟動前端

```powershell
cd C:\home\flowmint\frontend-v-nx
npm install
npm run dev
```

瀏覽器開啟 `http://127.0.0.1:8077/login`。

請使用資料庫中已建立並配置 Tenant membership／Role 的帳號；下方「本機測試帳號」僅適用於本機開發與驗收環境。

## 本機測試帳號

下列帳號供本機開發與驗收使用，密碼皆為 `admin99`。請勿將此組測試密碼沿用至正式環境。

| 類型 | 帳號 | 姓名 | 部門 | Role | 適合測試項目 |
| --- | --- | --- | --- | --- | --- |
| 系統管理者 | `admin` | 陳信宏 | 資訊部 | `admin` | 全系統管理與權限基準驗證 |
| BPM 管理者 | `tester` | 林冠宇 | 資訊部 | `BPM_ADMIN`、`FLOWMINT_OPERATIONS` | FlowMint 設定、設計與流程營運 |
| BPM 管理者 | `fm00830` | 江柏毅 | 資訊部 | `BPM_ADMIN`、`FLOWMINT_OPERATIONS` | FlowMint 設定、設計與流程營運 |
| BPM 管理者 | `fm00830e01` | 賴怡恩 | 資訊部 | `BPM_ADMIN`、`FLOWMINT_OPERATIONS` | FlowMint 設定、設計與流程營運 |
| 一般使用者 | `steven` | 張志豪 | 董事長室 | `COMMON01` | 工作區、發起申請與簽核 |
| 一般使用者 | `tiffany` | 王雅婷 | 人力資源部 | `COMMON01` | 工作區、發起申請與簽核 |
| 一般使用者 | `fm00210` | 李佳穎 | 國內業務部 | `COMMON01` | 工作區、發起申請與簽核 |
| 一般使用者 | `fm00710` | 洪嘉宏 | 財務部 | `COMMON01` | 工作區、發起申請與簽核 |
| 一般使用者 | `fm00410` | 劉俊廷 | 生產部 | `COMMON01` | 製造單位工作區、發起申請與簽核 |
| 一般使用者 | `fm00420` | 楊欣怡 | 生產管理部 | `COMMON01` | 製造單位工作區、發起申請與簽核 |
| 一般使用者 | `fm00430` | 蘇柏宇 | 設備維護部 | `COMMON01` | 製造單位工作區、發起申請與簽核 |

## Production Build

### Backend

在 repository 的 `backend` 目錄執行 Maven package；`-am` 會一併建置 `app` 依賴的 `base`、`core` 模組：

```powershell
cd C:\home\flowmint\backend
mvn -pl app -am clean package
```

建置成功後，Spring Boot Maven Plugin 會產生可執行 JAR：

```text
C:\home\flowmint\backend\app\target\core-app-0.0.5-SNAPSHOT.jar
```

JAR 檔名中的版本取自 `backend/app/pom.xml`；版本調整後請使用 `app/target` 內實際產生的檔名。正式啟動前先在
同一個 process environment 配置資料庫密碼、加密 key、Mail Server 等環境變數，設定用途見
[部署環境變數與敏感設定說明](backend/doc/38-部署環境變數與敏感設定說明.md)。

PowerShell 啟動範例：

```powershell
cd C:\home\flowmint\backend
$env:JASYPT_ENCRYPTOR_PASSWORD = "replace-with-strong-secret"
$env:FM_DATASOURCE_ENCRYPTION_KEY = "replace-with-independent-base64-key"
$env:FM_AI_ENCRYPTION_KEY = "replace-with-independent-base64-key"
$env:FM_EXTERNAL_API_KEY_PEPPER = "replace-with-independent-base64-pepper"
java -jar app\target\core-app-0.0.5-SNAPSHOT.jar
```

啟動成功後預設監聽 `http://127.0.0.1:8088`。正式環境可交由 Windows Service、Docker、Kubernetes 或其他
程序管理器執行同一個 `java -jar` 命令；不要只保持在互動式終端機中執行。

### Frontend

```powershell
cd C:\home\flowmint\frontend-v-nx
npm ci
npm run build
```

Nuxt 採 SPA 模式。Production build 輸出由 Nuxt／Nitro 建立於 `.output`。

本機驗證 build 結果可使用專案已定義的 `preview` script：

```powershell
npm run preview
```

`npx nuxi start` 在 Nuxt 3 是 `preview` 的別名，也能用於本機預覽；它需要保留專案依賴，不作為正式部署的
Node server 啟動入口。

正式以 Node.js 執行 Nitro server：

```powershell
$env:NODE_ENV = "production"
node --env-file=.env .output/server/index.mjs
```

Node.js 20 的 `--env-file=.env` 會載入 `PORT` 等執行期環境變數。正式部署也可以由 Windows Service、Docker、
Kubernetes 或程序管理器直接注入環境變數；部署時只需要 build 產生的 `.output` 與對應執行環境。

## 權限與 Tenant 邊界

FlowMint 以程式權限控制功能入口，以流程權限控制實際單據操作：

- UI Program 由 `tb_sys_prog`、Role／Permission 控制選單與頁面入口。
- Runtime API 仍會在後端重新驗證登入者、Tenant、Task assignee／candidate 與操作政策。
- Tenant 從 `X-FlowMint-Tenant` Header 取得，敏感 API 的 body 不接受 `tenantId` 覆寫。
- Actor 從 Spring Security Context 取得，body 不接受操作者帳號。
- 系統管理員或 `FLOWMINT_OPERATIONS` 可使用 Incident、流程監控及營運報表。
- 流程設計、表單設計與主檔維護應分別配置對應 Program 權限。

Program 註冊不等於授權。匯入註冊 SQL 後仍必須在正式權限管理流程中配置角色。

## 通知、Email 與 SLA

Email 寄送流程如下：

```text
FlowMint event
  → fm_notification (IN_APP / SENT)
  → fm_notification (EMAIL / PENDING)
  → TbSysMailHelper Outbox
  → SendMailHelperJob 寄送與重試
  → FmNotificationDeliverySyncJob 回寫 EMAIL / SENT
```

注意事項：

- SMTP 連線、認證與限制請依「快速開始／設定後端／Mail Server／SMTP 設定」配置。
- 寄件者由系統代碼 `CNF/CNF_CONF001` 管理；寄信排程由 `CNF/CNF_CONF002` 控制。
- 收件地址來自同 Tenant、啟用且在有效期間內的 `fm_employee.EMAIL`。
- 員工沒有 Email 時只保留站內通知，不阻斷流程。
- Notification Template 位於 `tb_sys_template`／`tb_sys_template_param`。
- `FmTaskDeadlineNotificationJob` 每五分鐘檢查期限。
- SLA 以曆時小時計算。
- 郵件排程以 `fm_notification` 保存重試狀態，第三次失敗後轉為 `FAILED`。

## 測試與品質檢查

### Backend compile

```powershell
cd C:\home\flowmint\backend
mvn -pl app -am -DskipTests compile
```

### FlowMint 相關測試

```powershell
cd C:\home\flowmint\backend
mvn -pl app "-Dtest=Fm*Test" test
```

若要執行特定測試：

```powershell
mvn -pl app "-Dtest=FmNotification*Test,FmProcessInstanceMapperXmlTest" test
```

### Frontend production build

```powershell
cd C:\home\flowmint\frontend-v-nx
npm run build
```

### Diff 格式檢查

```powershell
cd C:\home\flowmint
git diff --check
```

測試環境目前可能輸出 Log4j `appLog` appender、Mockito dynamic agent 或 Nuxt chunk-size 警告；應分辨警告與真正的 compile／test failure。

## 建議驗收流程

1. 驗證登入、登出、Token refresh 與瀏覽器重新整理還原。
2. 驗證 Tenant membership 與跨 Tenant 拒絕。
3. 開啟「組織人員資料檢查（`FM_PROG002D0007Q`）」，驗證四個檢查區塊並修正影響主管解析的問題。
4. 建立並發布表單及 BPMN 流程版本。
5. 驗證申請中心分類／搜尋、一般起單、合法代申請、單據編號與重複送出冪等。
6. 驗證有附件及無附件表單、表單內／側邊附件一致、權限下載，以及待辦核准不誤判附件異動。
7. 驗證待辦、核准、退回、補件、駁回、撤回與完成。
8. 驗證申請摘要的目前關卡／簽核人，以及 BPMN 流程圖首次與重複開啟、節點標色和參與者權限。
9. 驗證轉派、代理、加簽及 Approval Group 多人模式。
10. 驗證表單、指派與操作快照不可變。
11. 驗證站內通知、Email Outbox、期限提醒及逾時通知。
12. 製造 Resolver 失敗，驗證 Incident Retry／Reassign／Terminate；另製造 Groovy 成功、timeout、契約錯誤及外部服務失敗，驗證執行歷程、原始輸入 Retry、最新表單 Recalculate、request ID 冪等與跨 Tenant 拒絕。
13. 驗證流程監控、稽核明細、分頁與營運報表。
14. 以 `COMMON01` 驗證「我的流程紀錄」可查本人申請、發起及簽核過的流程、多重關係去重及詳情；另以無關帳號、跨 Tenant 帳號與 `BPM_ADMIN` 驗證不會越權。
15. 使用台灣／中國大陸組織與時區情境執行完整 E2E。
16. 使用接近正式量級的資料執行 SQL `EXPLAIN` 與效能測試。

## 驗收與使用限制

- 完整交付仍需正式資料 E2E 與實際量級效能驗證。
- 最近完成的附件、申請追蹤、目前簽核人及 BPMN 進度仍需重新啟動完整環境後，以申請人和實際簽核人執行瀏覽器回歸。
- AI 解說尚未以真實 Provider Key、正式網路與多帳號完成 E2E；冷卻時間、每日額度、呼叫限流及 Provider 回應大小保護仍須依第 29 章補齊；第一版不解析附件。
- Data Action 仍需 `QUERY`／`COMMAND` 真實全流程、多帳號瀏覽器、跨資料庫、實際資料量與專屬 Incident 維運驗收。
- Groovy System Task 核心功能及 Flowable／MariaDB E2E 已完成，但仍需多帳號瀏覽器、正式權限與部署環境回歸。Groovy 是供可信任 IT 人員使用的主 JVM 腳本能力，不是執行不受信任程式碼的安全沙箱；timeout 也不保證能強制終止惡意或不合作的執行緒。
- 業務表單及流程須由導入人員依企業規則配置。
