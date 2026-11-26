# AI 智能电商优惠系统

![Java](https://img.shields.io/badge/java-17-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/spring%20boot-3.5-6DB33F?logo=springboot&logoColor=white)
![Spring AI](https://img.shields.io/badge/spring%20ai-1.0-6DB33F)
![MySQL](https://img.shields.io/badge/mysql-8.0-4479A1?logo=mysql&logoColor=white)
![pgvector](https://img.shields.io/badge/postgresql-16%2Bpgvector-4169E1?logo=postgresql&logoColor=white)
![Vue](https://img.shields.io/badge/vue-3-42B883?logo=vuedotjs&logoColor=white)
![License](https://img.shields.io/badge/license-MIT-green)

基于 **Spring Boot 3 + Spring AI** 的电商优惠 AI 购物助手后端：ReAct 智能体 + RAG 知识库检索 + 工具调用（含联网/文件处理）+ 多轮记忆 + 优惠券计算，配合 MySQL 业务库与 PostgreSQL(pgvector) 向量库。

> 仓库包含后端工程（`backend/`）、前端工程（`vue-discount-web/`）、数据库脚本（`sql/`），以及部署运维脚本（`docker/`、`.tools/preflight.ps1`）。前端与后端并行开发中，`vue-discount-web/` 目前**尚未构建出 `dist/`**，所以 Docker 编排里的 `web` 服务仍是占位容器，见 [§10 已知限制](#10-已知限制)。

---

## 1. 项目简介

后端是一个多模块 Maven 工程，打包为单个 Spring Boot 可执行 jar（`discount-ai-shop.jar`，内嵌 Tomcat，端口 8080）。核心能力：

| 能力 | 说明 |
|---|---|
| 智能对话 | `POST /api/ai/chat`（一次性返回）与 `POST /api/ai/chat/stream`（SSE 逐字输出） |
| ReAct 智能体 | 多轮「思考-调用工具-观察」循环（默认最多 6 轮），可编排多步任务 |
| 工具调用 | 商品/优惠/订单/知识库查询、联网搜索与网页抓取、文件下载解析等，注册在 `discount-ai` 的 `ToolRegistry` |
| RAG 知识库 | 文档切分 → 向量化 → pgvector 存储（HNSW 余弦索引）→ 相似度检索（top-k=5） |
| 多轮记忆 | Spring AI JDBC ChatMemory 持久化到 MySQL（表 `spring_ai_chat_memory`） |
| MCP | 已引入 `spring-ai-starter-mcp-client` 依赖，代码中预留 MCP 工具接入与熔断计数（`RedisKeys.mcpCircuit`）；`application.yml` 中还没有 MCP 服务端配置段 |
| 鉴权与权限 | Sa-Token + JWT，权限点由 AOP 校验（`sys_permission` 表） |
| 可观测 | `/actuator/health`、`/api/ai/kb/health`、工具调用日志与 token 用量统计接口 |
| 缓存 | 本地缓存（默认，无需 Redis）或 Redis，由 `CACHE_TYPE` 切换 |

---

## 2. 技术栈与版本

| 技术 | 版本 | 说明 |
|---|---|---|
| JDK | **17** | `maven.compiler.release=17`；本机实际用 JDK 21 构建（IntelliJ 自带 JBR），产物为 Java 17 字节码 |
| Spring Boot | **3.5.5** | 父 POM `spring-boot-starter-parent` |
| Spring AI | **1.0.1** | BOM 统一管理；ChatClient / RAG / ChatMemory / Tool |
| Spring AI Alibaba DashScope | **1.0.0.4** | 通义千问（对话 + Embedding），与 Spring AI 1.0.1 严格对齐 |
| MyBatis-Plus | 3.5.7 | 数据访问（`discount-dao`） |
| Sa-Token | 1.39.0 | 鉴权（含 JWT 模块） |
| iText 7 | 7.2.5 | PDF 生成/解析（含 font-asian 中文字体） |
| Jsoup | 1.17.2 | 网页抓取解析 |
| MySQL | **8.0** | 业务库 `ai_shop`，19 张表 |
| PostgreSQL | **16 + pgvector** | 向量库 `ai_shop_vector`，`vector_store` 表 + HNSW 索引 |
| Redis | 7（**可选**） | `CACHE_TYPE=redis` 时需要；默认 `local` 不需要 |
| Maven | 3.9 | 官方镜像 `maven:3.9-eclipse-temurin-17`（Docker）；本机用 IntelliJ 内置 Maven |
| Vue 3 + Vite | Vue ^3.5.13 / Vite ^5.4.11 | 前端 `vue-discount-web/`：TypeScript ~5.6、Element Plus ^2.9.3、Tailwind ^3.4.17、Pinia ^2.3.0、vue-router ^4.5.0；dev 端口 5173，`/api` 代理到 8080 |
| Nginx | alpine | Docker 部署时统一入口，负责 SSE 反代 |

---

## 3. 目录结构

```text
ai电商优惠系统/
├── README.md                     # 本文件
├── .env                          # 本机开发环境变量（含密钥，已被 .gitignore 忽略，勿提交）
├── .gitignore
├── 开发设计文档.md                # 需求与设计文档（验收标准、模块划分出处）
│
├── backend/                      # 多模块 Maven 工程
│   ├── pom.xml                   # 父 POM（聚合 6 个模块，锁定 Spring AI / DashScope 版本）
│   ├── discount-common/          # 通用：Result、异常、常量、工具类、RedisKeys
│   ├── discount-model/           # 实体 / DTO / VO
│   ├── discount-dao/             # Mapper 接口 + XML + 分页
│   ├── discount-service/         # 业务服务（商品/优惠券/订单/用户/文件）
│   ├── discount-ai/              # AI 能力层：Provider 装配、ReAct Agent、RAG、工具、观测
│   └── discount-web/             # Web 层：Controller、鉴权、CORS、全局异常、启动类
│       └── target/discount-ai-shop.jar   # 打包产物（finalName=discount-ai-shop）
│
├── vue-discount-web/              # 前端工程（Vue 3 + Vite + TS + Element Plus + Tailwind）
│   ├── package.json              # dev: vite(5173) / build: vue-tsc --noEmit && vite build
│   ├── vite.config.ts            # /api 代理到 http://localhost:8080，SSE 关缓冲；产物 outDir=dist
│   ├── index.html  tsconfig.json  tailwind.config.js  postcss.config.js
│   └── src/                      # api/ components/ layouts/ lib/ router/ stores/ styles/ types/ views/
│       └── (dist/ 尚未构建，见 §10)
│
├── sql/                          # 数据库脚本（本次未改动）
│   ├── schema-mysql.sql          # MySQL 业务库建表（19 张表，幂等但会 DROP 重建）
│   ├── data-init.sql             # 初始化数据（类目/商品/优惠规则/券模板/权限点）
│   └── pgvector-init.sql         # PostgreSQL 向量库（vector 扩展 + vector_store + HNSW）
│
├── docker/                       # 【本次新增】容器化部署
│   ├── Dockerfile                # 后端镜像：多阶段构建（Maven 构建 → JRE 运行）
│   ├── .dockerignore             # 构建上下文忽略规则（需复制到仓库根才生效，见文件头说明）
│   ├── docker-compose.yml        # 6 服务编排：mysql / pgvector / redis / backend / web / nginx
│   ├── .env.example              # 环境变量模板（复制为 docker/.env 后使用）
│   └── nginx/
│       └── nginx.conf            # 反向代理配置（含 SSE 专用 location）
│
├── .tools/                       # 本机开发工具链（已被 .gitignore 忽略）
│   ├── build.ps1                 # 构建脚本（固定 JDK/Maven，走本地仓库 + 阿里云镜像）
│   ├── preflight.ps1             # 【本次新增】环境就绪自检（纯 ASCII，PS 5.1 兼容）
│   ├── e2e.ps1                   # 端到端验收（自动启停后端 + 真实 LLM 调用）
│   ├── settings.xml              # Maven settings（镜像源）
│   ├── jars/                     # 依赖 jar 集合（preflight 的 JDBC 探针从这里取驱动）
│   └── m2repo/ mvn-home/         # 本地 Maven 仓库与 Maven 发行版
│
└── tools/                        # 本机调试用 Java 小工具（已编译到 tools/classes）
    ├── src/com/discount/ai/tools/
    │   ├── DbInitTool.java       # 数据库初始化工具（建库 + 执行 3 个 sql 脚本）
    │   ├── HttpProbe.java        # HTTP 探测（本机 curl 的 TLS 受限，用 JDK HttpClient 替代）
    │   └── ...
    └── classes/                  # 编译产物（preflight / e2e 直接 -cp 调用）
```

---

## 4. 快速开始

### 4.1 前置条件

| 场景 | 需要 |
|---|---|
| 本机开发 | JDK 17+（脚本固定用 `C:\Program Files\JetBrains\IntelliJ IDEA 2025.2.4\jbr`）、IntelliJ 内置 Maven、MySQL 8、PostgreSQL 16+pgvector；Redis 可选 |
| Docker | Docker Desktop（`docker compose` v2+）。**验证 compose 语法不需要守护进程**，但 `up` 必须先启动 Docker Desktop |
| 前端开发（可选） | Node 18+ 与 npm，工作目录 `vue-discount-web/` |
| 都要 | 至少一个模型 API Key（见 [§7](#7-ai-provider-切换指南)） |

> `.tools/build.ps1` 与 `.tools/preflight.ps1` 里的 JDK / Maven 路径是按 **IntelliJ IDEA 2025.2.4** 写死的。你的 IDE 版本不同就改脚本开头的 `JbrHome`（和 build.ps1 的 `MvnCmd`）。

**先跑一次环境自检：**

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\preflight.ps1
```

- **怎么确认成功**：逐项打印 `[PASS]` / `[FAIL]`，最后一行形如 `===== preflight: 14/19 passed =====`；有 FAIL 时脚本以退出码 1 结束（不会崩）。
- 其中 `GET /actuator/health`、`GET /api/ai/kb/health` 两项**要求后端已启动**，后端没跑时它们就是 FAIL，属正常现象。
- Redis 未装、前端未启动也会各自 FAIL：前者只在 `CACHE_TYPE=redis` 时才需要，后者见 §10。

---

### 4.2 路径 A：本机开发

```powershell
# --- 步骤 1：构建后端（产物 backend\discount-web\target\discount-ai-shop.jar）---
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\build.ps1 package -DskipTests
```

- **怎么确认成功**：末尾输出 `==> BUILD OK`，且 `backend\discount-web\target\discount-ai-shop.jar` 存在（约 74 MB）。
- 失败时输出 `==> BUILD FAILED (exit N)`，往上翻编译错误即可。

```powershell
# --- 步骤 2：初始化数据库（首次或需要重建时；会 DROP 重建表，注意数据丢失）---
# 三种方式任选，见 §5；下面这条不需要本机装 mysql 客户端
$cp = "tools\classes;.tools\jars\*"
java -cp $cp com.discount.ai.tools.DbInitTool `
  --mysql-url jdbc:mysql://localhost:3306 --mysql-user root --mysql-password 123456 `
  --pg-url jdbc:postgresql://localhost:5432/postgres --pg-user postgres --pg-password 123456 `
  --sql-dir ./sql
```

- **怎么确认成功**：输出 `[1/6]`…`[6/6]` 全部通过，末尾 `=== 数据库初始化完成 ===`，并打印 `校验表数量: 19 张`、`商品行数: 10`、`pgvector 版本: 0.x.x`。表数量在**后端启动过之后**会显示 20（多一张 Spring AI 自动创建的 `spring_ai_chat_memory`，见 Q8），属正常。

```powershell
# --- 步骤 3：把 .env 加载进当前进程环境（后端读的是环境变量，不直接读 .env 文件）---
# 必须按 UTF-8 显式读取：PowerShell 5.1 默认按 ANSI 解码，.env 里的中文注释会导致丢行
$lines = [System.IO.File]::ReadAllLines("$PWD\.env", (New-Object System.Text.UTF8Encoding($false)))
foreach ($l in $lines) {
  if ($l -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$') {
    [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim(), 'Process')
  }
}

# --- 步骤 4：启动后端 ---
java -Dfile.encoding=UTF-8 -jar backend\discount-web\target\discount-ai-shop.jar
```

- **怎么确认成功**：日志出现 `Started AiShopApplication in x.xxx seconds`；另开一个终端访问 `http://localhost:8080/actuator/health` 返回 `"status":"UP"`，`http://localhost:8080/api/ai/kb/health` 返回 `"overall":"UP"`。
- 前台运行，`Ctrl+C` 停止。

```powershell
# --- 步骤 5（可选）：启动前端 dev server ---
cd vue-discount-web
npm ci            # 或 npm install
npm run dev       # Vite，监听 http://127.0.0.1:5173
```

- **怎么确认成功**：终端打印 `Local: http://127.0.0.1:5173/`；浏览器打开该地址能渲染登录页。前端的 `/api` 请求由 Vite 代理到 `http://localhost:8080`（同源 `/api/...`，不需要另配 CORS）。
- 生产构建：`npm run build`（`vue-tsc --noEmit && vite build`），产物在 `vue-discount-web/dist/`。
- 只跑后端不跑前端时，跳过本步即可；此时 `preflight.ps1` 的「frontend reachable」会 FAIL。

> 想一条命令跑完「加载 .env → 启动 → 真实调用 LLM 验收 → 自动关停」，直接用 §8 的 `.tools\e2e.ps1`。

---

### 4.3 路径 B：Docker

```powershell
# --- 步骤 1：准备环境变量（compose 的 ${VAR} 插值读的是 docker\.env）---
Copy-Item docker\.env.example docker\.env
notepad docker\.env        # 至少填 DEEPSEEK_API_KEY / DASHSCOPE_API_KEY，并确认端口映射（见下方⚠）
```

```powershell
# --- 步骤 2：（建议）让 .dockerignore 生效 ---
# Docker 只认「构建上下文根目录」下的 .dockerignore，本项目上下文是仓库根
Copy-Item docker\.dockerignore .dockerignore
```

```powershell
# --- 步骤 3：先做静态校验（不需要 Docker 守护进程）---
docker compose -f docker/docker-compose.yml config
```

- **怎么确认成功**：无报错地打印出合并后的完整配置（6 个 service），退出码 0。

```powershell
# --- 步骤 4：启动全部 6 个服务（需先启动 Docker Desktop）---
docker compose -f docker/docker-compose.yml up -d --build
docker compose -f docker/docker-compose.yml ps
```

- **怎么确认成功**：`mysql` / `pgvector` / `redis` 显示 `(healthy)`，`backend`、`web`、`nginx` 显示 `Up`；浏览器打开 `http://localhost/` 能看到页面，`http://localhost/api/ai/kb/health` 返回 `"overall":"UP"`。
- 首次启动 MySQL 要执行建表 + 初始化数据，`backend` 会等三个基础设施 healthy 后才启动，耐心等 1~2 分钟。
- **看不到日志**：`docker compose -f docker/docker-compose.yml logs -f backend`。

> ⚠ **端口冲突（本机实测踩过）**：本机若已经装了 MySQL / PostgreSQL / Redis，3306 / 5432 / 6379 会被占用，`up` 会报 `port is already allocated`。改 `docker/.env` 里的 `MYSQL_HOST_PORT` / `PG_HOST_PORT` / `REDIS_HOST_PORT`（例如 3307 / 5433 / 6380）即可——容器之间仍走服务名 + 容器内标准端口，不受影响。当前这台机器上 3306 与 5432 都已被本机服务占用，所以 Docker 路径**必须**改这两项。

停止服务：

```powershell
docker compose -f docker/docker-compose.yml down       # 保留数据卷
docker compose -f docker/docker-compose.yml down -v    # 连数据卷一起删（会重新执行 sql 初始化脚本）
```

---

## 5. 数据库初始化

三个脚本：`sql/schema-mysql.sql`（19 张表）、`sql/data-init.sql`（初始数据）、`sql/pgvector-init.sql`（向量库）。**三种方式任选其一**。

> ⚠ `schema-mysql.sql` 内部是 `DROP TABLE IF EXISTS` 后重建，`pgvector-init.sql` 也会 `DROP TABLE vector_store`。重复执行 = 清空已有数据（商品/订单/向量全部重建），生产环境务必先备份。

### 方式 1：用本仓库的 DbInitTool（推荐，本机无 mysql/psql 客户端时）

```powershell
$cp = "tools\classes;.tools\jars\*"
java -cp $cp com.discount.ai.tools.DbInitTool `
  --mysql-url jdbc:mysql://localhost:3306 --mysql-user root --mysql-password 123456 `
  --pg-url jdbc:postgresql://localhost:5432/postgres --pg-user postgres --pg-password 123456 `
  --sql-dir ./sql
```

它会：创建库 `ai_shop` → 执行 `schema-mysql.sql` → 执行 `data-init.sql` → 校验表数/商品数 → 创建库 `ai_shop_vector` → 执行 `pgvector-init.sql` → 打印 pgvector 版本、向量维度、行数。

**预期输出结尾**：`=== 数据库初始化完成 ===`。

### 方式 2：用 mysql / psql 客户端

```powershell
# MySQL：注意 PowerShell 不支持 "<" 输入重定向，用 cmd /c 包一层
cmd /c "mysql -uroot -p123456 -e \"CREATE DATABASE IF NOT EXISTS ai_shop DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci\""
cmd /c "mysql -uroot -p123456 ai_shop < sql\schema-mysql.sql"
cmd /c "mysql -uroot -p123456 ai_shop < sql\data-init.sql"

# PostgreSQL + pgvector（必须用带 pgvector 的实例，否则 CREATE EXTENSION vector 会失败）
psql -U postgres -c "CREATE DATABASE ai_shop_vector"
psql -U postgres -d ai_shop_vector -f sql/pgvector-init.sql
```

**预期结果**：`SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='ai_shop'` = 19；`SELECT count(*) FROM product` > 0。

### 方式 3：Docker 自动执行

`docker/docker-compose.yml` 已把三个脚本挂到 `/docker-entrypoint-initdb.d/`（按 `01-`/`02-` 前缀顺序执行），且 MySQL 设置了 `MYSQL_DATABASE=ai_shop`，脚本会默认作用在该库上（脚本内部没有 `CREATE DATABASE`/`USE`，靠的就是这个默认库）。

- 只在**数据卷首次创建**时执行一次。改了 `sql/` 想重跑：`docker compose -f docker/docker-compose.yml down -v` 后再 `up`。

---

## 6. 配置说明

完整模板见 **`docker/.env.example`**（本机开发可参照同样的键写根目录 `.env`）。后端通过**环境变量**读取配置（`application.yml` 里是 `${VAR:default}` 形式），Spring Boot 松散绑定会把 `DB_HOST` 映射到 `db.host` 之类；少数几个变量有固定的映射关系，见下表备注。

### 6.1 数据库

| 变量 | 说明 | 默认 | 容器内取值 |
|---|---|---|---|
| `DB_HOST` / `DB_PORT` | MySQL 地址 | `localhost` / `3306` | `mysql` / `3306` |
| `DB_USER` / `DB_PASSWORD` | MySQL 账号 | `root` / `123456` | 同 `MYSQL_ROOT_PASSWORD` |
| `SPRING_DATASOURCE_URL` | 覆盖 `spring.datasource.url` 整体 | 由 `DB_HOST` 拼接 | `jdbc:mysql://mysql:3306/ai_shop?...` |
| `PG_HOST` / `PG_PORT` | PostgreSQL 地址 | `localhost` / `5432` | `pgvector` / `5432` |
| `PG_USER` / `PG_PASSWORD` | PostgreSQL 账号 | `postgres` / `123456` | 同 `POSTGRES_PASSWORD` |
| `PG_DATABASE` | 向量库名 | `ai_shop_vector` | 同左 |
| `APP_VECTOR_DATASOURCE_JDBC_URL` | 覆盖 `app.vector.datasource.jdbc-url`（**连字符→下划线、全大写**） | 由 `PG_HOST` 拼接 | `jdbc:postgresql://pgvector:5432/ai_shop_vector` |

### 6.2 缓存 / AI / 安全

| 变量 | 说明 | 默认 | 必填？ |
|---|---|---|---|
| `CACHE_TYPE` | `local`（无需 Redis）或 `redis` | `local` | 否 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接 | `localhost` / `6379` / 空 | `CACHE_TYPE=redis` 时必填 |
| `AI_CHAT_PROVIDER` | 对话 Provider：`deepseek` / `qwen` / `openai` / `none` | `deepseek` | 否 |
| `AI_EMBEDDING_PROVIDER` | Embedding Provider：`qwen` / `openai` / `none` | `none` | 否 |
| `DEEPSEEK_API_KEY` | DeepSeek Key | 空 | `AI_CHAT_PROVIDER=deepseek` 时**必填** |
| `DASHSCOPE_API_KEY` | 通义千问 Key | 空 | `AI_CHAT_PROVIDER=qwen` 或 `AI_EMBEDDING_PROVIDER=qwen` 时**必填** |
| `EMBEDDING_DIMENSIONS` | 向量维度，**必须与 `sql/pgvector-init.sql` 的 `VECTOR(1024)` 一致** | `1024` | 改模型时必改 |
| `JWT_SECRET` | Sa-Token JWT 签名密钥 | 开发默认值 | 生产**必填**（≥32 字符随机串） |
| `FILE_SIGN_SECRET` | 文件下载链接签名密钥 | 开发默认值 | 生产**必填** |
| `CORS_ORIGINS` | 允许的前端来源，逗号分隔 | `http://localhost:5173,http://127.0.0.1:5173` | 跨域直连时必填 |
| `ADMIN_DEFAULT_PASSWORD` | admin 初始口令（启动时写成 BCrypt） | `Admin@123` | 生产建议修改 |
| `FILE_SANDBOX` / `FILE_BASE_URL` | 文件沙箱目录 / 对外基础 URL | `./data/files` / `http://localhost:8080/api/file` | 否 |
| `SEARCH_API_URL` / `SEARCH_API_KEY` | 联网搜索工具（留空则禁用搜索） | 空 | 否 |

### 6.3 Compose 专用（不是后端环境变量）

`MYSQL_HOST_PORT` / `PG_HOST_PORT` / `REDIS_HOST_PORT` / `BACKEND_HOST_PORT` / `NGINX_HOST_PORT`：宿主机端口映射，默认 `3306/5432/6379/8080/80`。端口冲突时改这里。

---

## 7. AI Provider 切换指南

两个开关（`AI_CHAT_PROVIDER` 对话、`AI_EMBEDDING_PROVIDER` 向量化）互相独立，对应 `application.yml` 的 `app.provider.chat` / `app.provider.embedding`，由 `AiProviderConfig` 的 `@ConditionalOnProperty` 装配。

### ⚠ 最关键的一条约束

**DeepSeek 只提供对话（Chat）接口，不提供 Embedding 接口。** 所以：

- `AI_CHAT_PROVIDER=deepseek` 时，**RAG 检索仍然需要 `DASHSCOPE_API_KEY`**（Embedding 走通义千问）。
- 没有 DashScope Key 就把 `AI_EMBEDDING_PROVIDER` 设为 `none`：系统能正常启动，但**向量检索关闭**，知识库 ETL 不产出向量，智能体退化为「纯工具调用」模式（`/api/ai/kb/health` 里 `pgvector` 一项会显示 `DISABLED: 未启用 Embedding Provider`，这是**刻意关闭而非故障**，`overall` 仍为 UP）。

### 三种推荐组合

| 组合 | 你有哪个 Key | 配置 | 效果 |
|---|---|---|---|
| A. 只有 DeepSeek | `DEEPSEEK_API_KEY` | `AI_CHAT_PROVIDER=deepseek`<br>`AI_EMBEDDING_PROVIDER=none` | 对话 + 工具调用可用；RAG 关闭 |
| B. 只有 DashScope | `DASHSCOPE_API_KEY` | `AI_CHAT_PROVIDER=qwen`<br>`AI_EMBEDDING_PROVIDER=qwen` | 对话 + 工具 + RAG 全可用（对话用 qwen） |
| C. 两个都有（推荐） | 两个 Key | `AI_CHAT_PROVIDER=deepseek`<br>`AI_EMBEDDING_PROVIDER=qwen` | 对话用 DeepSeek、向量用通义千问，**RAG 全功能** |

无 Key 只想跑通启动流程：`AI_CHAT_PROVIDER=none` + `AI_EMBEDDING_PROVIDER=none`（AI 接口不可用，其余业务接口正常）。

### 切换步骤

1. 改 `docker/.env`（Docker）或根目录 `.env`（本机）里的两个开关与对应 Key。
2. 若换了 Embedding 模型导致维度变化：同步改 `EMBEDDING_DIMENSIONS`，并把 `sql/pgvector-init.sql` 的 `VECTOR(1024)` 改成同值，然后 `DROP TABLE vector_store` 重建 + 重跑 ETL（否则插入向量报维度不匹配）。
3. 重启后端，用 `GET /api/ai/kb/health` 确认 `chatProvider` / `embeddingProvider` / `ragEnabled` 三个字段符合预期。

---

## 8. 验收与自检

### 8.1 环境自检：`.tools/preflight.ps1`

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\preflight.ps1
```

检查 6 组 19 项：JDK（java/javac）、产物与 `.env`、5 个本机端口（netstat）、MySQL 表数与商品行数（JDBC）、pgvector 扩展/表/维度（JDBC）、后端两个健康接口（HTTP）。

- **预期输出**：每项 `[PASS]`/`[FAIL]`，最后 `===== preflight: X/19 passed =====`；有 FAIL 时 `exit 1`。
- 设计上**容忍后端未启动**：那两个 HTTP 项会 FAIL 并提示，脚本不会崩。
- 本机实测（MySQL + PostgreSQL 已启动、后端未启动、Redis 未装、前端未启动）：`14/19 passed`，5 个 FAIL 分别是 Redis 6379、后端 8080、前端 5173/80、以及两个需要后端在跑的 HTTP 项。

### 8.2 构建：`.tools/build.ps1`

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\build.ps1 compile
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\build.ps1 package -DskipTests
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\build.ps1 test
```

- **预期输出**：开头打印 `==> JDK / Maven / Goal`，结尾 `==> BUILD OK`；失败为 `==> BUILD FAILED (exit N)` 且退出码非 0。`package` 后生成 `backend\discount-web\target\discount-ai-shop.jar`。

### 8.3 端到端验收：`.tools/e2e.ps1`

```powershell
# 前提：数据库已初始化、docker/.env 或根目录 .env 里有有效的 DEEPSEEK_API_KEY、8080 端口空闲
powershell -NoProfile -ExecutionPolicy Bypass -File .tools\e2e.ps1
```

它自己完成：加载 `.env` → 启动后端（等 `Started AiShopApplication`）→ `/actuator/health` → admin 登录取 token → 商品列表 → **真实 LLM 对话** → 多轮记忆 → 权限校验（未登录访问订单被拒）→ 优惠券试算 → `/api/ai/kb/health`，最后关停后端。

- **预期输出**：`===== RESULT: PASS=n FAIL=0 =====`（全绿），并附上两轮对话、kb health、试算结果原文。
- 若启动失败，脚本会打印 `APPLICATION FAILED` 附近日志并以退出码 1 结束。
- 该脚本会**真实调用大模型**（消耗 token 与额度）。

> 本次改造过程中**未运行** `e2e.ps1`（会消耗真实 API 额度且需要重启后端），其"预期输出"依据脚本源码中的断言与打印语句整理。

---

## 9. 常见问题（FAQ）

### Q1. 启动/ETL 报 `type "vector" does not exist` 或 `extension "vector" is not available`

PostgreSQL 没装 pgvector 扩展。pgvector **不是** PostgreSQL 自带扩展。

- 用 Docker：必须用带扩展的镜像 `pgvector/pgvector:pg16`（compose 已配好）。
- 本机安装：装 `postgresql-16-pgvector` 包后，在 `ai_shop_vector` 库执行 `CREATE EXTENSION IF NOT EXISTS vector;`（需要超级用户）。
- 验证：`SELECT extversion FROM pg_extension WHERE extname='vector';` 有行即成功。preflight 的「pgvector extension installed」项就是查这个。

### Q2. 报 `relation "vector_store" does not exist`

`sql/pgvector-init.sql` 没执行，或执行到了别的库。该脚本必须在 `ai_shop_vector` 库里跑：

```powershell
psql -U postgres -d ai_shop_vector -f sql/pgvector-init.sql
```

Docker 场景若改了脚本想重跑：脚本只在数据卷首次创建时执行，需要 `docker compose -f docker/docker-compose.yml down -v` 再 `up`。

### Q3. 插入向量报维度不匹配（`expected 1024 dimensions, not 1536`）

`EMBEDDING_DIMENSIONS` 与 `vector_store.embedding` 的 `VECTOR(N)` 不一致。两者必须严格相等（当前都是 1024，对应 `text-embedding-v3`）。

- 修：统一改 `EMBEDDING_DIMENSIONS` + `sql/pgvector-init.sql` 的 `VECTOR(N)`，然后 `DROP TABLE vector_store;` 重建并**重新跑全量 ETL**（旧向量维度不同，不能复用）。
- 自查维度：`SELECT format_type(atttypid, atttypmod) FROM pg_attribute WHERE attrelid='vector_store'::regclass AND attname='embedding';` → `vector(1024)`。
- ⚠ 注意：`sql/pgvector-init.sql` 末尾注释里写的 `atttypmod - 4 AS dim` 对 pgvector 是**错的**（pgvector 的 `atttypmod` 就等于维度，没有 varlena 的 4 字节偏移，实测 `atttypmod=1024` 对应 `vector(1024)`，按 `-4` 会得到 1020）。请以 `format_type(...)` 的结果为准。`.tools/preflight.ps1` 已用 `format_type` 判断。

### Q4. 调用 AI 报 401 / `invalid api key` / `Authentication Fails`

- Key 填错、过期，或 `AI_CHAT_PROVIDER` 与 Key 不匹配（例如 provider 是 `deepseek` 却只填了 `DASHSCOPE_API_KEY`）。
- 环境变量没生效：后端读的是**进程环境变量**，不是 `.env` 文件本身；用 §4.2 步骤 3 的方式加载，或直接用 `e2e.ps1`（它会自动加载）。
- 用 `GET /api/ai/kb/health` 看 `chatProvider` / `embeddingProvider` 是否为预期值。

### Q5. DeepSeek 报 `Insufficient Balance`（402）或欠费类错误

DeepSeek 账户余额不足。充值，或临时切到通义千问：`AI_CHAT_PROVIDER=qwen` + 填 `DASHSCOPE_API_KEY`。这类错误是上游返回的业务错误，不是系统 bug——后端会把错误信息透出在响应/日志里。

### Q6. 前端能看到回答，但 SSE 不逐字输出（等很久后整段蹦出来）

九成是 Nginx 缓冲。必须让 `/api/ai/chat/stream` 走**独立的 location**并关闭一切缓冲：

```nginx
location /api/ai/chat/stream {
    proxy_pass http://backend:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection        "";
    proxy_buffering off;
    proxy_cache off;
    proxy_request_buffering off;
    chunked_transfer_encoding on;
    gzip off;
    proxy_read_timeout 300s;   # 必须大于后端 SseEmitter 的 180s
}
```

本仓库 `docker/nginx/nginx.conf` 已经这样配好（`/api/` 那段 120s 超时不会影响它，nginx 取最长前缀匹配）。

- 排查：`curl -N -X POST http://localhost/api/ai/chat/stream -H "Authorization:Bearer <token>" -H "Content-Type: application/json" -d "{\"question\":\"你好\"}"`，看是否逐个 chunk 出现。
- 也别用浏览器 DevTools 的"响应预览"判断——有些浏览器会把流式响应缓存到结束才显示；用 Network 面板的 EventStream 或 `curl -N`。
- 若直连 8080 正常、走 80 不正常，就一定是 Nginx 这一层。

### Q7. 浏览器报 CORS 被拒（`No 'Access-Control-Allow-Origin' header`）

- 把前端来源**原样**加进 `CORS_ORIGINS`（含协议和端口，逗号分隔，不要带空格、结尾不要斜杠），例如 `http://localhost:5173`；改完要重启后端。
- `http://localhost:5173` 与 `http://127.0.0.1:5173` 是**两个不同的来源**，都要写。
- 走 Docker 的 nginx 同源代理（`http://localhost/api/...`）时不存在跨域问题，此时可以不配。

### Q8. 报 `Table 'ai_shop.spring_ai_chat_memory' doesn't exist`（或大写 `SPRING_AI_CHAT_MEMORY`）

Spring AI 的 JDBC 会话记忆表。`application.yml` 已设 `spring.ai.chat.memory.repository.jdbc.initialize-schema=always`（MySQL 非嵌入式库必须显式 `always` 才会自动建表），正常情况下**后端首次启动时会自动创建**——本机实测启动后 `ai_shop` 库里就多出这张表（所以 19 张业务表 + 它 = 20 张，preflight 因此按 `>= 19` 判断）。

排查：

- 数据库账号没有建表权限（用 root 或授予 `CREATE`）。
- 手工建过小写同名表但查询用大写（或反之）。MySQL 在 Linux 上表名**区分大小写**，`lower_case_table_names=0` 时 `spring_ai_chat_memory` 与 `SPRING_AI_CHAT_MEMORY` 不是同一张表。
- 完全连不上库时先看 `GET /actuator/health` 的 `db` 组件是否 DOWN。

### Q9. 启动失败：`No qualifying bean of type 'ChatClient.Builder'` / `AiProviderConfig` 条件不匹配

Provider 配错或配重了。该项目的 ChatModel/EmbeddingModel 由 `AiProviderConfig` 显式装配（不走 Spring AI 自动装配，因为 DashScope 的自动装配不遵守 `spring.ai.model.*` 选择器，两者同时启用会产生两个 ChatModel，使 `@ConditionalOnSingleCandidate` 的 `ChatClient.Builder` 无法创建）。

- 检查 `AI_CHAT_PROVIDER` / `AI_EMBEDDING_PROVIDER` 是否是**允许的取值**（`deepseek|qwen|openai|none` 与 `qwen|openai|none`）。写了 `gpt`、`aliyun` 之类非法值 → 没有任何 ChatModel Bean → 启动失败。
- 检查对应的 Key 是否已配置（`deepseek` 需要 `DEEPSEEK_API_KEY`，`qwen` 需要 `DASHSCOPE_API_KEY`）。
- 严格按 [§7](#7-ai-provider-切换指南) 的三种组合来配，不要自己拼组合。

### Q10. `docker compose up` 报 `port is already allocated`

宿主机端口被占（本机装了 MySQL/PostgreSQL/Redis 最常见）。改 `docker/.env` 的 `MYSQL_HOST_PORT` / `PG_HOST_PORT` / `REDIS_HOST_PORT` 为 3307 / 5433 / 6380 等空闲端口。查占用：`netstat -ano | findstr :3306`。

### Q11. 改了 `sql/*.sql` 但 Docker 里没生效

MySQL / PostgreSQL 官方镜像只在**数据卷为空**时执行 `/docker-entrypoint-initdb.d/` 下的脚本。已存在数据卷时改动不会重放：

```powershell
docker compose -f docker/docker-compose.yml down -v
docker compose -f docker/docker-compose.yml up -d --build
```

`-v` 会删除数据卷（**数据全丢**），生产环境不要这么干，请手工执行 SQL。

### Q12. 中文乱码 / 日志里出现问号 / 中文回答变成 `???`

- 启动必须带 `-Dfile.encoding=UTF-8`（compose 的 ENTRYPOINT 与 §4.2 的命令都已带）。
- Windows 控制台可先执行 `chcp 65001` 再启动。
- MySQL 库/表必须是 `utf8mb4`（`schema-mysql.sql` 已指定；compose 也给 mysqld 传了 `--character-set-server=utf8mb4`）。

### Q13. PowerShell 报「无法加载文件 … 因为在此系统上禁止运行脚本」

执行策略限制。统一用 `powershell -NoProfile -ExecutionPolicy Bypass -File <脚本路径>` 运行，不要直接 `.\build.ps1`。

### Q14. `.tools` 下的 `.ps1` 出现中文乱码或语法错误

Windows PowerShell 5.1 按 ANSI/GBK 读取 `.ps1`，脚本里出现非 ASCII 字符会破坏解析。因此本仓库的 `build.ps1`、`e2e.ps1`、`preflight.ps1` **一律纯 ASCII**，中文测试载荷放在 Java 源码里。改脚本时请保持这一约定。

---

## 10. 已知限制

1. **前端尚未构建产物**：`vue-discount-web/`（Vue 3.5 + Vite 5 + TS + Element Plus + Tailwind + Pinia）工程已就位，但还没有 `dist/`，因此 `docker/docker-compose.yml` 的 `web` 服务按部署约定用 `nginx:alpine` 占位（访问 `/` 是 nginx 默认欢迎页），仅用于打通「nginx → web」链路。前端构建并接入镜像/卷的两种方式写在 compose 的 `web` 服务注释里。前端没跑或没构建时，`preflight.ps1` 的「frontend reachable」一项会 FAIL。
2. **`.dockerignore` 位置**：受本次「只新建 `docker/**`」的约束，忽略规则文件放在 `docker/.dockerignore`；Docker 只认构建上下文根目录下的同名文件，因此构建前需 `Copy-Item docker\.dockerignore .dockerignore`（详见该文件头部说明）。不复制只是上下文变大，不影响镜像内容。
3. **未做镜像实测**：本次只做了 `docker compose config` 静态校验（退出码 0）。本机 Docker 守护进程未启动，`docker compose up --build`、`nginx -t`、镜像内 `mvn` 构建均未实际运行。
4. **`.tools/e2e.ps1` 未运行**（消耗真实 API 额度）。
5. **MCP 仅有依赖与预留**：`spring-ai-starter-mcp-client` 已引入，代码里有 MCP 工具清单/名冲突/熔断计数的预留，但 `application.yml` 中尚无 MCP 服务端配置段，未接入任何真实 MCP Server。

---

## License

[MIT](LICENSE)
