# vue-discount-web — AI 智能电商优惠系统前端

Vue 3 + Vite + TypeScript + Vue Router 4 + Pinia + Element Plus + Tailwind CSS + axios 实现的商城前端，
覆盖商品浏览、领券、购物车、下单、**AI 购物助手（流式对话 + 工具调用可视化）**、下载中心与管理后台。

后端为 Spring Boot 服务，监听 `http://localhost:8080`，所有接口前缀 `/api`。

---

## 1. 环境要求

| 工具 | 版本 |
|---|---|
| Node.js | 18+（本项目在 Node 24 / npm 11 下验证） |
| npm | 9+ |

## 2. 安装依赖

```bash
cd vue-discount-web
npm install
```

> 若本机 npm 全局缓存目录不可写（EPERM），把缓存改到项目内目录：
>
> ```powershell
> $env:npm_config_cache="<项目根>\.tools\npm-cache"; npm install
> ```
>
> 若在受限沙箱/CI 中运行且 npm 生命周期脚本无法派生子进程（报 `spawn EPERM`），
> 可跳过脚本安装：`npm install --ignore-scripts`。此时 `esbuild` 的二进制校验脚本不会执行，
> 但 `node_modules/@esbuild/win32-x64/esbuild.exe` 已由 npm 装好，
> 通过环境变量指向它即可正常构建/启动：
>
> ```powershell
> $env:ESBUILD_BINARY_PATH="<项目根>\vue-discount-web\node_modules\@esbuild\win32-x64\esbuild.exe"
> npm run build
> ```
>
> 项目根目录已提供 `.tools\web.ps1` 自动完成上述两步：`powershell -File .tools\web.ps1 build`。

## 3. 启动开发服务器

```bash
npm run dev
```

打开 `http://127.0.0.1:5173/`。

**dev proxy**：`vite.config.ts` 里已把 `/api` 代理到 `http://localhost:8080`：

```ts
server: {
  port: 5173,
  proxy: {
    '/api': { target: 'http://localhost:8080', changeOrigin: true }
  }
}
```

因此前端代码里的请求地址始终是同源的 `/api/...`，无需跨域配置。
代理还对 `text/event-stream` 响应额外设置 `X-Accel-Buffering: no` 并去掉 `content-encoding`，
保证 SSE 逐字输出不被攒批。

## 4. 构建生产包

```bash
npm run build      # vue-tsc --noEmit 类型检查 + vite build
npm run build:only # 跳过类型检查，仅打包
npm run preview    # 本地预览 dist/
```

产物输出到 `dist/`。

## 5. 生产部署（Nginx 反向代理）

把 `dist/` 作为静态根目录，并把 `/api` 反代到后端：

```nginx
server {
    listen       80;
    server_name  your-domain.com;

    root  /var/www/vue-discount-web/dist;
    index index.html;

    # history 模式路由回退
    location / {
        try_files $uri $uri/ /index.html;
    }

    location /api/ {
        proxy_pass         http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header   Host              $host;
        proxy_set_header   X-Real-IP         $remote_addr;
        proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;

        # ---- SSE（/api/ai/chat/stream）必须关闭缓冲，否则流式回答会被攒批 ----
        proxy_buffering    off;
        proxy_cache        off;
        proxy_read_timeout 300s;
        chunked_transfer_encoding on;
        add_header X-Accel-Buffering no;
    }
}
```

两种方式（dev proxy / Nginx 反代）对前端代码完全透明：都只需要保证
浏览器请求同源 `/api`。

> 如需指向其它后端地址，可在 `.env.local` 中设置
> `VITE_API_BASE=https://api.example.com/api`，`src/api/request.ts` 会优先使用它。

## 6. 接口契约要点（与后端严格对齐）

- 统一响应：`{"code":"A0000","message":"ok","data":...}`，
  **成功码是字符串 `"A0000"`**（不是数字 0）。
- `src/api/request.ts` 的响应拦截器在成功时**直接返回 `data`**；
  `code !== 'A0000'` 时用 `ElMessage.error(message)` 提示并 reject。
- 鉴权头：`Authorization: Bearer <token>`（登录返回 `data.token`，持久化在
  `localStorage.discount_token`）。
- HTTP 401 或 `code === 'A0201'` 时：先尝试 `POST /api/auth/refresh` 单飞刷新令牌并重放原请求；
  刷新失败则清除 token 并跳转 `/login?redirect=<原地址>`。
- 错误码：`A0201` 未登录、`A0301` 无权限、`A0409` 重复提交、`A0429` 限流、`A0501` AI 不可用。

## 7. SSE 流式对话

`src/lib/sse.ts` 的 `streamChat(payload, handlers, signal?, options?)` 使用
**`fetch` + `ReadableStream`**（不是 axios，也不是 EventSource——需要 POST + 自定义
`Authorization` 头），按 `\n\n` 切帧、解析 `event:` / `data:` 行，逐一分派 6 种事件：

| 事件 | data 结构 | 前端处理 |
|---|---|---|
| `session` | `{conversationId, sessionId, msgIndex}` | 记录会话 id，供后续追问与会话列表同步 |
| `tool_call` | `{name, callId, round, args}` | 立即插入**执行中**工具卡片（loading 状态） |
| `tool_result` | `{name, callId, success, result, costMs, error?}` | 按 `callId` 回填结果摘要、耗时、成功/失败 |
| `message` | `{delta}` | 追加到助手气泡，实现打字机渲染 |
| `done` | `{finish, usage, latencyMs}` | 记录 token 用量与端到端耗时，结束本轮 |
| `error` | `{code, message}` | 在消息区展示错误提示（如 A0501） |

回调：`onSession / onMessage / onToolCall / onToolResult / onDone / onError`
（另有 `onAbort`、`onFinally`）。「停止生成」通过传入的 `AbortController.signal` 中断 fetch 流。

## 8. 统一弹窗

**全工程禁用 `window.alert / window.confirm / window.prompt`**，统一使用
`src/lib/dialog.ts`：

- `showAppToast(message, type, duration)` —— 轻提示
- `openConfirmDialog({...})` —— 二次确认，返回 `Promise<boolean>`
- `openPromptDialog({...})` —— 单字段输入，返回 `Promise<string | null>`
- `showLoadingToast(message)` —— 可关闭的加载提示
- `describeErrorCode(code, fallback)` —— 错误码转中文文案

可用以下命令自查：

```bash
grep -rn "window\.alert\|window\.confirm\|window\.prompt" src/
```

## 9. 目录结构

```
vue-discount-web/
├── index.html  vite.config.ts  tailwind.config.js  postcss.config.js  tsconfig*.json
└── src/
    ├── main.ts  App.vue  env.d.ts
    ├── styles/main.css                 # Tailwind 入口 + 全局样式
    ├── types/                          # 全部领域类型（无 any 扩散）
    │   ├── api.ts                      # ApiResult / PageResult / 错误码
    │   ├── user.ts  product.ts  coupon.ts  order.ts  chat.ts  kb.ts  file.ts
    ├── api/                            # 一域一文件，统一 axios 实例
    │   ├── request.ts                  # 拦截器：token 注入、401 刷新、统一错误
    │   ├── auth.ts  user.ts  product.ts  coupon.ts  cart.ts  order.ts
    │   ├── chat.ts  kb.ts  admin.ts  file.ts
    ├── lib/
    │   ├── sse.ts                      # fetch + ReadableStream 解析 6 种 SSE 事件
    │   ├── dialog.ts                   # 统一弹窗封装（禁止原生弹窗）
    │   └── format.ts                   # 金额 / 时间 / 文件大小 / JSON 格式化
    ├── stores/                         # Pinia
    │   ├── user.ts                     # token 持久化、登录登出、用户信息
    │   ├── chat.ts                     # 会话列表、消息、流式拼接、工具卡片收集
    │   ├── cart.ts                     # 购物车行（合并商品快照）
    │   └── app.ts                      # 侧边栏等 UI 状态
    ├── layouts/ShopLayout.vue          # 商城布局（导航 / 页脚）
    ├── components/
    │   ├── chat/{MessageBubble,ToolCallCard,TypingIndicator,SessionList}.vue
    │   ├── product/ProductCard.vue
    │   └── common/{AppEmpty,AppPagination,PageHeader}.vue
    └── views/
        ├── LoginView.vue               # 登录 + 注册切换
        ├── HomeView.vue                # AI 助手入口 + 推荐商品
        ├── ProductListView.vue  ProductDetailView.vue
        ├── CouponCenterView.vue  MyCouponView.vue
        ├── CartView.vue                # 改数量 / 删除 / 试算 / 下单
        ├── OrderListView.vue  OrderDetailView.vue
        ├── ChatView.vue                # ★ AI 购物助手（核心页）
        ├── ProfileView.vue  DownloadCenterView.vue  NotFoundView.vue
        └── admin/
            ├── AdminLayout.vue  AdminDashboardView.vue
            ├── AdminProductView.vue  AdminPromotionView.vue
            ├── AdminKbView.vue  AdminEtlView.vue  AdminObserveView.vue
```

## 10. 路由与权限

| 路径 | 页面 | 权限 |
|---|---|---|
| `/login` | 登录 / 注册 | 公开 |
| `/` | 首页 | 公开 |
| `/products` `/product/:id` | 商品列表 / 详情 | 公开 |
| `/coupons` | 领券中心 | 公开（领取需登录） |
| `/my-coupons` `/cart` `/orders` `/order/:orderNo` `/chat` `/profile` `/downloads` | 需登录 | 登录 |
| `/admin/*` | 管理端 | `roleCode === 'ADMIN'` |

全局守卫（`src/router/index.ts`）：

- 未登录访问受保护路由 → 跳 `/login?redirect=<原地址>`；
- `/admin/*` 且角色不是 `ADMIN` → 提示无权限并跳首页；
- 已登录访问 `/login` → 跳首页。

## 11. 已知约束

- 后端未提供订单明细（`order_item`）查询接口，订单详情页展示订单主表字段与
  `couponDetail` 优惠快照（含计算过程），并在页面上明确提示这一点。
- 后端未提供管理端商品列表接口，管理端复用公开的 `/api/product/list` 分页接口。
- 后端未提供优惠规则删除接口，管理端通过把规则「状态」改为停用来下线规则。
- 文件上传接口不在当前后端开放范围内，知识库文档通过表单录入正文（`POST /api/ai/kb/documents`）。
