# 快速启动指南

面向「把系统跑起来用」的场景。完整设计与验收标准见 [开发设计文档.md](开发设计文档.md)，环境变量与模块说明见 [README.md](README.md)。

---

## 一、系统范围与已验证状态

**本系统只做两件事**：AI 推荐问答（`/chat`）与后台管理（`/admin`）。
不提供商品购买、不提供优惠券领取（无购物车/订单/券包/商品列表页）。
AI 会给**购买与领券的操作建议**，但券与交易都发生在商户平台。

以下为**本机实测结果**，不是设计目标：

| 项目 | 实测结果 |
|---|---|
| 后端启动 | ✅ 约 9 秒，`/actuator/health` = UP（MySQL + PostgreSQL 双数据源均 UP） |
| 管理员登录 | ✅ `admin` / `Admin@123` |
| AI 推荐 | ✅ 真实 DeepSeek 调用，返回中文建议 |
| **先查库** | ✅ 站内有货时只调 `productQuery + promotionCalc`，**不联网** |
| **库外商品** | ✅ `productQuery` 无结果 → 经 MCP 调 `webSearch`，给出站外价格与平台对比 |
| **联网搜索/抓取** | ✅ DeepSeek 官方 Search/Fetch（复用 `DEEPSEEK_API_KEY`） |
| **PDF 生成** | ✅ 经 MCP 生成，签名下载链接实测 HTTP 200 / `application/pdf` |
| 多轮记忆 | ✅ 第二轮能正确复述第一轮内容 |
| 每日 token 配额 | ✅ **不限量**（`app.ai.quota.daily-token-limit=0`，启动日志可见） |
| 单元 + 集成测试 | ✅ 43 个全部通过（`mvn verify`） |
| 工具总数 | ✅ 6 个（本地 2 + MCP 4） |

## 二、前置依赖

| 组件 | 版本 | 是否必需 | 说明 |
|---|---|---|---|
| JDK | 17+ | ✅ 必需 | 产物是 Java 17 字节码 |
| MySQL | 8.0 | ✅ 必需 | 业务库 `ai_shop` |
| PostgreSQL + pgvector | 16 + 0.8 | ✅ 必需 | 向量库 `ai_shop_vector` |
| Redis | 7 | ❌ 可选 | 默认 `CACHE_TYPE=local`，无需 Redis |
| Node.js | 18+ | ✅ 前端必需 | 仅前端开发服务器需要 |
| DeepSeek API Key | — | ✅ 必需 | AI 对话与工具调用 |
| 通义千问 API Key | — | ❌ 可选 | 仅在使用通义千问或 RAG 向量检索时需要 |

> **当前状态**：`.env` 中 `AI_EMBEDDING_PROVIDER=none`，即 **RAG 向量检索未启用**（无 Embedding Key）。
> 其余全部功能可用。若需要"知识库检索"能力，见第五节。

---

## 三、启动步骤

### 1. 初始化数据库（仅首次）

```powershell
# 业务库（MySQL）：建库建表 + 灌入种子数据
#   文件：sql/schema-mysql.sql、sql/data-init.sql
mysql -uroot -p123456 < sql/schema-mysql.sql
mysql -uroot -p123456 < sql/data-init.sql

# 向量库（PostgreSQL）：
#   文件：sql/pgvector-init.sql
psql -U postgres -d ai_shop_vector -f sql/pgvector-init.sql
```

### 2. 构建后端

```powershell
# 使用项目自带的构建脚本（自带 JDK/Maven 定位与镜像配置）
powershell -NoProfile -ExecutionPolicy Bypass -File ".\.tools\build.ps1" "package" "-DskipTests"

# 产物：backend\discount-web\target\discount-ai-shop.jar（约 74 MB，内嵌 Tomcat）
```

### 3. 启动后端

```powershell
java -jar backend\discount-web\target\discount-ai-shop.jar
```

启动后访问 <http://localhost:8080/actuator/health> 应返回 `{"status":"UP",...}`。

> 环境变量从项目根目录的 `.env` 读取（Spring Boot 不会自动加载该文件，
> 请在启动前 export，或直接使用 IDE 运行配置 / Docker Compose）。

### 4. 启动前端

```powershell
cd vue-discount-web
npm install        # 仅首次
npm run dev        # dev 服务器：http://127.0.0.1:5173
```

浏览器打开 <http://127.0.0.1:5173>，用 `admin` / `Admin@123` 登录。

> **注意**：`npm run dev` 会通过 Vite 代理把 `/api` 转发到 `localhost:8080`，
> 因此**必须先启动后端**。
>
> 在禁止 Node 派生子进程的受限环境中，`vite` 加载配置时会报
> `spawn EPERM`（esbuild 无法启动）。这是环境限制而非项目问题——
> 请在普通终端执行。前端源码本身已通过 `vue-tsc --noEmit` 类型检查（0 错误）。

### 5. 一键启动（备选，需 Docker 运行中）

```powershell
docker compose -f docker/docker-compose.yml up -d
```

启动 MySQL、PostgreSQL(pgvector)、Redis、后端、Nginx 五个服务。
> 前端 `web` 服务依赖 `vue-discount-web/dist/`，需先执行 `npm run build` 生成。

---

## 四、验证系统是否正常

```powershell
# 端到端验收（15 项断言）
powershell -NoProfile -ExecutionPolicy Bypass -File ".\.tools\e2e.ps1"

# 全端点冒烟（覆盖 53 个端点，会真实创建数据，运行前自动清理）
powershell -NoProfile -ExecutionPolicy Bypass -File ".\.tools\smoke-all.ps1"

# 单元 + 集成测试
powershell -NoProfile -ExecutionPolicy Bypass -File ".\.tools\build.ps1" "verify"
```

---

## 五、联网搜索与抓取（已接入 DeepSeek 官方 Search / Fetch）

「分析全网商品优惠」依赖 `webSearch` 与 `webPageFetch`。这两项能力跑在**独立的能力服务**
（`discount-mcp-tools`，:8090）里，主应用通过 **MCP** 接入，不编译进智能体。

### 5.1 通道优先级（自动降级）

| 顺序 | 通道 | 触发条件 | 说明 |
|---|---|---|---|
| ① | **DeepSeek 官方 Search** | 配置了 `DEEPSEEK_API_KEY`（默认就有） | 自研搜索引擎，`summary` 是给模型读的 600~800 字长摘要；**无需额外采购** |
| ② | 第三方搜索 API | 配置了 `SEARCH_API_URL` | Serper / Tavily / 博查 / Bing 等，开箱兼容 |
| ③ | 内置免密钥搜索 | 上面都不可用 | 抓 Bing 结果页；有结果但摘要常缺价格 |

`webPageFetch` 同理：先走官方 `POST /v1/tools/fetch`（直接返回 Markdown），
失败再回落 HTML 抓取（Jsoup + 域名白名单 + SSRF 校验）。

### 5.2 搜索语法（官方通道自动使用）

依据官方指南，搜索词支持 `site:`、`-site:`、`after:`、`before:`、`lang:`、`"精确短语"`。
本项目对价格类提问（含"价格/多少钱/便宜/比价/优惠…"）会自动追加：

```
<你的问题> site:jd.com OR site:tmall.com OR site:smzdm.com after:<今年>
```

**空结果不等于失败**：增强词若返回 `results: []`（HTTP 200 空数组），会自动用**原词重试一次**，
仍为空才降级到下一通道。这条逻辑很关键——少了它，加了语法反而会"把结果筛没"。

### 5.3 独立验证（不经过模型）

模型配额、限流都会影响对话，但**不影响这两项能力的判断**。所以能力服务提供了自检端点：

```powershell
# 搜索
curl "http://localhost:8090/selftest/search?q=iPhone%2016%20Pro%20价格&topN=5"
# 抓取（返回 Markdown）
curl "http://localhost:8090/selftest/fetch?url=https%3A%2F%2Fm.smzdm.com%2Fp%2F183863180%2F&maxChars=400"
```

日志（`.tools/cap.log`）会明确写出实际通道：

- `联网搜索完成(DeepSeek)` / `网页抓取完成(DeepSeek)` → 官方通道生效
- `联网搜索完成(API)` → 第三方 API 生效
- `内置搜索完成` → 前两条都不可用，降级到免密钥搜索
- `DeepSeek 搜索解析为空，降级` → 增强词无结果（随后会用原词重试）

### 5.4 计费与限速（官方通道）

- Search / Fetch 均按**成功请求次数**计费：5 元 / 1000 次；失败、无结果、超时不计费
- QPS：Search 100、Fetch 25（按账号，非按 Key）
- 常见错误：402 余额不足、429 超限、403/404 目标站点不可抓

### 5.5 "先查库、再联网"的行为保证

`productQuery` 查不到时，返回文案会明确指示模型"立即调用 `webSearch` 检索站外价格"。
实测链路（工具调用日志）：

```
productQuery ok=0 (3ms)  →  webSearch ok=1 (500ms)  →  给出站外价格 + 平台对比表
```

而站内**有货**时不联网，只走 `productQuery` + `promotionCalc`。

---

## 六、启用 RAG 知识库检索（可选）

DeepSeek **不提供** Embedding 接口，因此向量检索需要通义千问的 Embedding。
在 `.env` 中调整两项后重启：

```ini
DASHSCOPE_API_KEY=sk-你的通义千问Key
AI_EMBEDDING_PROVIDER=qwen
EMBEDDING_DIMENSIONS=1024
```

然后：

1. 用管理员登录 → 管理端「知识库」页 → 点「重建向量库」；
2. 或调用 `POST /api/ai/kb/etl/run`，body `{"type":"FULL"}`；
3. 用 `POST /api/ai/kb/search` 验证检索命中（body `{"query":"退换货政策"}`）。

---

## 七、切换模型 Provider

通过 `.env` 的 `AI_PROVIDER` 切换，无需改代码：

| `AI_PROVIDER` | 说明 |
|---|---|
| `deepseek` | 默认。OpenAI 兼容协议，`DEEPSEEK_BASE_URL=https://api.deepseek.com` |
| `qwen` | 通义千问，需 `DASHSCOPE_API_KEY` |
| `none` | 关闭 AI 能力，其余功能（商品/购物车/订单/优惠）仍可用 |

---

## 八、常见问题

| 现象 | 原因与处理 |
|---|---|
| 启动报 `未配置 xxx 的 API Key` | 这是**有意设计**的快速失败。在 `.env` 补 Key，或把对应 Provider 设为 `none` |
| 启动报 `关系 "sys_user" 不存在` | 双数据源装配异常。本项目已显式指定 `@Primary` MySQL，若出现请检查 `DataSourceConfig` 是否被改动 |
| 启动报 YAML `DuplicateKeyException` | `application.yml` 中出现重复键（如 `app.ai:` 与 `app.provider:`）。YAML 不允许同层重复键 |
| `Unknown column 'xxx'` | 实体与表结构漂移。运行 `tools/SchemaAuditTool` 做一致性审计 |
| 前端 `spawn EPERM` | 环境禁止 Node 派生子进程（esbuild 需要）。换普通终端执行 |
| 健康检查 `overall=DOWN` | 看具体项：`DOWN` = 真故障；`DEGRADED` = 已自动降级（如 Redis 不可用时降级本地缓存，功能不受影响）；`DISABLED` = 刻意关闭 |
| 登录后"用着用着突然 401" | 已修复（`sa-token.max-login-count: -1`）。若仍出现，检查是否多实例部署但未把 token 存入 Redis |

---

## 九、已知限制

| 限制 | 说明 |
|---|---|
| RAG 检索需 Embedding Key | 默认关闭；开通后可用 |
| MCP **客户端**未接真实 Server | 服务端已验证（`GET /mcp/sse` 正常）；客户端注册与工具名冲突合并逻辑已单元测试覆盖 |
| 前端 `dist/` 未构建 | 本环境禁止 esbuild 派生子进程，需在普通终端执行 `npm run build` |
| 未做性能压测 | 未纳入当前交付目标 |
| 通义千问路径未实测 | 代码已实现并条件装配，但缺 Key 未做真实调用验证 |
