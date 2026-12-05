# Owner Project Plans APP

对外展示用的 **项目看板** Android App：项目状态、版本号、更新日志时间线，数据由 Supabase Realtime 推送，Room 做本地缓存，接口层不需要登录（anon 只读）。

- 技术栈：Jetpack Compose（Kotlin 2.3.20 / Compose BOM 2026.03.00 → Compose 1.10.5）· Miuix `top.yukonga.miuix.kmp:miuix:0.8.8` · supabase-kt `3.9.0`（postgrest + realtime，Ktor OkHttp 引擎）· Room 2.8.5
- minSdk 26 / targetSdk 35 / compileSdk 36 / JDK 21
- 没有 Hilt / Koin / Navigation Compose：依赖手写容器，页面切换用 `when (selectedTab)`

## 目录结构

```
Owner_Project_Plans_APP/
├── .github/workflows/android.yml          # push main → assembleDebug → 上传 APK
├── supabase/schema.sql                    # 建表 + RLS + 示例数据（含 Realtime 手工步骤说明）
├── gradle/libs.versions.toml              # 版本集中管理
├── local.properties.example               # SUPABASE_URL / SUPABASE_ANON_KEY 模板
└── app/src/main/
    ├── AndroidManifest.xml                # <queries> 声明 com.tencent.mobileqq
    ├── res/mipmap-*/ic_launcher*.png       # 应用图标（关于页 Image 也用它）
    └── java/cn/tychina/ownerplans/
        ├── OwnerPlansApp.kt               # Application + 依赖容器
        ├── MainActivity.kt
        ├── data/
        │   ├── model/Models.kt            # ProjectStatus / ChangeType / ProjectWithVersions
        │   ├── local/                     # Room：Entities / Dao / AppDatabase
        │   ├── remote/                    # Supabase DTO + client + mapper
        │   └── repository/ProjectRepository.kt
        ├── ui/
        │   ├── AppRoot.kt                 # Miuix Scaffold + NavigationBar 两个 Tab
        │   ├── project/                   # 项目页 + 卡片 + 时间线
        │   ├── about/AboutScreen.kt       # 图标 / 名称 / 版本 / 加群卡片
        │   ├── components/StatusBadge.kt
        │   └── theme/                     # AppTheme、变更类型色
        └── util/                          # QQ 跳转、外链、日期格式化
```

## 快速开始

1. **建表**：Supabase Dashboard → SQL Editor，整段执行 [`supabase/schema.sql`](supabase/schema.sql)。
2. **开 Realtime**（**必须手工做，SQL 无法代替**）：Dashboard → Database → Replication → `supabase_realtime` → 勾选 `projects`、`versions`、`change_items`。不开的话 App 只能拿到冷启动那一次快照。
3. **配置密钥**：复制 `local.properties.example` 为 `local.properties`，填入 `SUPABASE_URL`、`SUPABASE_ANON_KEY`。
4. **构建**：`./gradlew assembleDebug`，产物在 `app/build/outputs/apk/debug/app-debug.apk`。

CI 里不需要 `local.properties`：`app/build.gradle.kts` 会先读 `local.properties`，再回退到环境变量，GitHub Actions 用 Secrets 注入即可。没配密钥时 App 仍可启动（只显示本地缓存，不会崩）。

## 数据流

```
Supabase Realtime ──selectAsFlow()──▶ ProjectRepository ──upsert/删除差集──▶ Room
                                                                             │
                                                          combine 三张表 ◀────┘
                                                                 │
                                                    StateFlow<List<ProjectWithVersions>>
                                                                 │
                                                              Compose UI
```

- UI 只订阅本地库，所以**离线、冷启动、Realtime 掉线**都有内容可看。
- `selectAsFlow()` 每次发射的是整表快照，Repository 用「upsert + 删除不在快照里的行」实现同步（远端删项目 → 本地级联删除 versions / change_items）。
- `refresh()` 只是冷启动兜底，不是主要同步手段。
- Realtime 断线后按 2s → 60s 退避无限重连。

## Supabase 表结构

| 表 | 关键列 |
| --- | --- |
| `projects` | `id` uuid PK、`name`、`description`、`status`（`active`/`maintaining`/`archived`）、`repo_url`、`sort_order`、`updated_at` |
| `versions` | `id` PK、`project_id` → `projects.id` **on delete cascade**、`version`、`released_at`、`notes` |
| `change_items` | `id` PK、`version_id` → `versions.id` **on delete cascade**、`type`（`added`/`changed`/`fixed`/`removed`）、`content`、`sort_order` |

RLS：三张表都 `enable row level security`，`select` 对 `anon` 开放（`using (true)`），写入策略留空（MVP 无写入口）。SQL 文件里同时给了「向 projects 追溯」的策略写法，供以后做私有项目时替换。

## QQ 群跳转

- 群号：**1136863260**，写在 `app/build.gradle.kts` 的 `QQ_GROUP_NUMBER`，运行时通过 `BuildConfig` 读取。
- 协议：`mqqwpa://im/chat?chat_type=group&uin=1136863260&version=1`（**必须是 `uin`**，`gid` / `group_uin` 会提示参数错误）。
- `Intent.ACTION_VIEW` + `resolveActivity()` 判定；判定失败弹 Miuix Snackbar「未检测到手机QQ」。
- `AndroidManifest.xml` 里已声明 `<package android:name="com.tencent.mobileqq" />`，不声明的话 Android 11+ 会把 QQ 误判为未安装。

## 实现说明（与需求描述的细微差异）

三处刻意的取舍，都写在代码注释里：

1. **`selectAsFlow()` 在 realtime-kt 包里，且必须带主键**：supabase-kt 3.x 的签名是 `selectAsFlow(primaryKey: KProperty1<T, *>)`，包名为 `io.github.jan.supabase.realtime`（不是 `postgrest.query`），并标了 `@SupabaseExperimental`——`app/build.gradle.kts` 里已统一 `optIn`。
2. **「查看 Release / 下载」放在展开后的更新日志区域最底部**：卡片收起时不显示，避免把纯展示卡片变成导航入口。
3. **图标用 PNG 而不是 adaptive icon XML**：`painterResource(R.mipmap.ic_launcher)` 无法渲染 `AdaptiveIconDrawable`，关于页会直接崩。所以 `res/mipmap-*dpi/` 里放的是各密度 PNG；如果以后要加 adaptive icon，请另建 `@mipmap/ic_launcher_adaptive` 给 Launcher 用，关于页继续用 PNG。

## 版本矩阵（已按 Miuix 0.8.8 的真实元数据对齐）

`Miuix 0.8.8` 的构建产物决定了整条版本链，不能按“Kotlin 2.1 / BOM 2025”的旧组合走。以下是解包其 Maven 元数据后的实测结论：

| 证据 | 结论 |
| --- | --- |
| `miuix-android-0.8.8.module` → `org.jetbrains.kotlin:kotlin-stdlib:2.3.20` | **Kotlin 必须 2.3.20**（低版本会报 `compiled with a newer version of Kotlin`） |
| `miuix-android-0.8.8.module` → `org.jetbrains.compose.foundation:foundation:1.10.3` → `androidx.compose.foundation:foundation:1.10.5` | **Compose BOM 取 2026.03.00**（其 foundation 正是 1.10.5） |
| `miuix-android-0.8.8.aar!/META-INF/com/android/build/gradle/aar-metadata.properties` → `minCompileSdk=36` | **compileSdk 必须 36**（targetSdk 保持 35） |
| 坐标是 `top.yukonga.miuix.kmp:miuix`（不是 `miuix-ui-android`），KMP 根模块通过 Gradle Module Metadata 自动选中 `-android` 变体 | 依赖写法已改为 `miuix` |

配套：AGP 8.13.2、Gradle 8.14.3、KSP 2.3.15（KSP 2.3.x 起与 Kotlin 版本解耦，只要求 KGP ≥ 2.2.10 / Gradle ≥ 8.13）。

## 推送到 GitHub

```bash
git init
git add .
git commit -m "feat: public showcase app with realtime sync and about tab"
git branch -M main
git remote add origin git@github.com:TY-China/Owner_Project_Plans_APP.git
git push -u origin main
```

推之前先在仓库 Settings → Secrets and variables → Actions 里加 `SUPABASE_URL`、`SUPABASE_ANON_KEY`，否则 CI 出来的 APK 是「无数据源」版本（能启动，只读缓存）。
