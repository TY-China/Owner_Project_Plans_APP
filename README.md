# Owner Project Plans

对外展示用的 **项目看板**：Android 客户端展示项目状态、版本号与更新日志时间线；WebUI 管理端维护数据；中间由一层 Go 后端（BFF）代理 Supabase 并提供缓存与 SSE 推送。

> **客户端不再直连 Supabase。** Android 只认识 `API_BASE_URL`，所有 Supabase 凭据只存在于 Go 后端的环境变量里。

```
┌─────────────────┐        HTTP + SSE        ┌──────────────────┐        PostgREST        ┌────────────┐
│  Android (Compose) │ ──────────────────────▶ │  Go BFF (Gin)      │ ──────────────────────▶ │  Supabase  │
│  Room 本地缓存      │ ◀────────────────────── │  SQLite 缓存 + SSE │ ◀────────────────────── │  Postgres  │
└─────────────────┘    GET /api/projects      └──────────────────┘   每 30s 增量同步        └────────────┘
                                                     ▲
                                                     │ 登录后 CRUD（JWT）
                                              ┌──────┴───────┐
                                              │ Vue3 WebUI   │  //go:embed 进同一个二进制
                                              └──────────────┘
```

## 仓库结构

```
Owner_Project_Plans_APP/
├── app/                                  # Android 客户端（Compose + Miuix + Room + OkHttp SSE）
├── server/                               # Go 后端（Gin + GORM + SQLite + SSE + 内嵌 WebUI）
├── web/                                  # Vue 3 + Vite + Element Plus 管理端
├── supabase/schema.sql                   # 四张表 + RLS + updated_at 触发器 + 示例数据
├── build.sh                              # 一键：构建 WebUI → 嵌入 → 编译 Linux 二进制
├── .env.example                          # 后端环境变量模板（值全部为空）
├── local.properties.example              # Android 的 API_BASE_URL 模板
└── .github/workflows/
    ├── android.yml                       # push main → assembleDebug → 上传 APK
    └── server.yml                        # 改动 server/ 或 web/ → 构建 Linux 二进制
```

## 部署顺序（重要）

**必须先部署 Go 后端，再安装 Android 客户端。** 客户端里没有任何 Supabase 地址或密钥，后端不在线时它只能显示本地缓存（首次安装就是空列表）。

1. **部署后端**：按 [`server/README.md`](server/README.md) 操作（Supabase 建表 → 配 `.env` → systemd → Nginx 反代）。
2. **让客户端指向后端**：
   - 本地调试：复制 `local.properties.example` 为 `local.properties`，`API_BASE_URL=http://10.0.2.2:8080`（模拟器访问宿主机）。
   - 真机 / 生产：`API_BASE_URL=https://your-domain.com`。
   - CI：在仓库 Secrets 里加 `API_BASE_URL`，`android.yml` 会透传给 `BuildConfig`。
3. **构建 APK**：`./gradlew assembleDebug`（或直接下载 CI artifact）。

没配 `API_BASE_URL` 时不会编译失败，会回落到 `http://10.0.2.2:8080`；但**release 包禁止明文 HTTP**（`usesCleartextTraffic=false`），生产必须配 HTTPS 地址。

## 安全边界

| 凭据 | 存放位置 | 会不会进客户端 |
| --- | --- | --- |
| `SUPABASE_SECRET_KEY` | 仅后端环境变量（`.env`，已 gitignore） | ❌ 绝不 |
| `SUPABASE_PUBLISHABLE_KEY` | 仅后端环境变量 | ❌ 不 |
| `ADMIN_PASS_HASH` / `JWT_SECRET` | 仅后端环境变量 | ❌ 不 |
| `API_BASE_URL` | `local.properties` / CI Secret / `BuildConfig` | ✅ 只是地址 |

- 客户端 `app/build.gradle.kts` 已删除全部 Supabase 依赖（postgrest-kt / realtime-kt / auth-kt / Ktor），换成 `okhttp` + `okhttp-sse`。
- 代码里不存在任何硬编码的 Supabase URL 或 key；`.env.example` 里所有值都是空的。

## Android 客户端

- 技术栈：Jetpack Compose（Kotlin 2.3.20 / Compose BOM 2026.03.00）· Miuix `top.yukonga.miuix.kmp:miuix:0.8.8` · Room 2.8.5 · OkHttp 4.12（+ okhttp-sse）
- minSdk 26 / targetSdk 35 / compileSdk 36 / JDK 21
- 没有 Hilt / Koin / Navigation Compose：依赖手写容器，两个 Tab 用 `when (selectedTab)` 切换

### 数据流

```
GET /api/projects ──▶ ProjectRepository ──upsert + 删除差集──▶ Room
                                                              │
SSE /api/events ──event: update──▶ refresh()          combine 三张表
                                                              │
                                              StateFlow<List<ProjectWithVersions>>
                                                              │
                                                        Compose UI
```

- **UI 只读 Room**：冷启动先渲染缓存，网络请求失败也不白屏。
- **SSE 只当信号用**：收到 `event: update` 就整体拉一次 `/api/projects`，不解析事件体，后端加字段不用升级客户端。
- **断线重连**：1s → 2s → 4s … 封顶 60s，带抖动；同一时刻只有一个重连任务。
- **并发合并**：多条 SSE 事件同时到达时，`Mutex.tryLock()` 保证只跑一次网络请求。

### 关键文件

| 文件 | 作用 |
| --- | --- |
| `data/remote/ApiClient.kt` | OkHttp 客户端，`BASE_URL` 来自 `BuildConfig.API_BASE_URL` |
| `data/remote/SseClient.kt` | `okhttp-sse` 订阅 `/api/events`，指数退避重连 |
| `data/remote/Dtos.kt` | 嵌套 DTO（项目→版本→变更/Release）+ 扁平化到 Room 实体 |
| `data/repository/ProjectRepository.kt` | 拉取、写库（按外键顺序）、组装 `StateFlow` |

## Go 后端（BFF）

- Gin 路由 + GORM + `github.com/libtnb/sqlite`（纯 Go，`CGO_ENABLED=0`）
- 启动全量同步 → 每 30 秒增量同步（`updated_at > last_sync`）→ 变更写入 SQLite 并广播 SSE
- 读接口只查 SQLite；写接口先写 Supabase（secret key），成功后再更新缓存并广播
- 管理端 WebUI 通过 `//go:embed` 打进同一个二进制，非 `/api/*` 路径做 SPA fallback

详细部署、systemd、Nginx（含 SSE 配置）见 [`server/README.md`](server/README.md)。

## 数据库

`supabase/schema.sql` 可重复执行，包含：

| 表 | 关键列 |
| --- | --- |
| `projects` | `id` uuid PK、`name`、`description`、`status`（`active`/`maintaining`/`archived`）、`repo_url`、`sort_order`、`updated_at` |
| `versions` | `id` PK、`project_id` → `projects.id` **on delete cascade**、`version`、`released_at`、`notes`、`updated_at` |
| `change_items` | `id` PK、`version_id` → `versions.id` **on delete cascade**、`type`（`added`/`changed`/`fixed`/`removed`）、`content`、`sort_order`、`updated_at` |
| `releases` | `id` PK、`version_id` → `versions.id` **on delete cascade**、`platform`、`url`、`size_bytes`、`notes`、`published_at`、`updated_at` |

RLS：四张表 `select` 对 `anon` 开放（`using (true)`）；写入策略留空，后端用 secret key 绕过。

> **Realtime 必须手工开**（SQL 不能完全代替）：Dashboard → Database → Replication → `supabase_realtime` → 勾选四张表。虽然后端不依赖 Realtime（它自己轮询），但如果你以后想让后端改成监听推送，这一步是前提。

## QQ 群跳转

- 群号 **1136863260**，写在 `app/build.gradle.kts` 的 `QQ_GROUP_NUMBER`，运行时读 `BuildConfig`。
- 协议：`mqqwpa://im/chat?chat_type=group&uin=1136863260&version=1`（**必须是 `uin`**）。
- `Intent.ACTION_VIEW` + `resolveActivity()` 判定，失败弹 Snackbar「未检测到手机QQ」。
- `AndroidManifest.xml` 已声明 `<package android:name="com.tencent.mobileqq" />`（Android 11+ 包可见性）。

## 版本矩阵（已按 Miuix 0.8.8 的真实元数据对齐）

| 证据 | 结论 |
| --- | --- |
| `miuix-android-0.8.8.module` → `kotlin-stdlib:2.3.20` | **Kotlin 2.3.20** |
| 同文件 → `compose.foundation:1.10.3` → `androidx.compose.foundation:1.10.5` | **Compose BOM 2026.03.00** |
| `aar-metadata.properties` → `minCompileSdk=36` | **compileSdk 36**（targetSdk 35） |
| 坐标是 `top.yukonga.miuix.kmp:miuix`（不是 `miuix-ui-android`） | 依赖写法为 `miuix` |

配套：AGP 8.13.2、Gradle 8.14.3、KSP 2.3.15。

## CI

- `android.yml`：push main → JDK 21 → `./gradlew assembleDebug` → 上传 `app-debug` artifact。需要 Secret `API_BASE_URL`（可选）。
- `server.yml`：`server/**` 或 `web/**` 变动时触发 → Node 22 构建前端 → Go 1.25 编译 → 上传 `ownerplans-server-linux-amd64`。

## 与原始需求的细微差异

1. **`checkout` 用 `git clone` 代替 `actions/checkout`**：本仓库在 `fetch origin +<sha>:refs/...` 模式下稳定报 `couldn't find remote ref <sha>`，按分支 clone 才能拿到代码（两个工作流一致）。
2. **Release 不在卡片上单独展示**：客户端仍会解析并入库 `releases`，但 UI 保持原设计——卡片底部按钮跳转固定的 Releases 页面。
3. **删除只能靠全量同步收敛**：Supabase 删除行不会产生「updated_at 变更」，增量同步看不到；因此后端重启会做一次全量同步，管理员也可以在 WebUI 点「立即同步」。
4. **`web/package-lock.json` 的 `resolved` 统一指向 `registry.npmjs.org`**：npm 12 起默认 `allow-remote=none`，lock 里若写着第三方镜像地址（如 `registry.npmmirror.com`），换台机器 `npm ci` 会直接报 `Fetching packages of type "remote" have been disabled`。改写为官方源后，npm 的 `replace-registry-host=npmjs` 会自动把它映射到你本地配置的镜像，本地和 CI 都能装。

