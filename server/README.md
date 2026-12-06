# Go 后端（BFF）

Android 客户端与 Supabase 之间的一层代理：**读走本地 SQLite 缓存，写直连 Supabase，变更通过 SSE 广播**。

```
Supabase  ──(publishable key, 每 30s 增量)──▶  SQLite  ──(GET /api/projects)──▶  Android / WebUI
    ▲                                            │
    └──────(secret key, WebUI 写操作)────────────┘──▶ SSE /api/events（扇出给所有在线客户端）
```

这样做的三个理由：

1. **密钥不出服务端**：客户端拿不到任何 Supabase key，泄露 APK 也读不到写权限。
2. **抗抖动**：Supabase 再慢/再断，读接口只查本地 SQLite，App 不会白屏。
3. **一次请求拿全量**：客户端不用自己拼三张表，`/api/projects` 直接返回嵌套结构。

## 目录

```
server/
├── main.go            # 启动、路由装配、优雅关闭
├── config.go          # 环境变量读取与校验（缺一个就拒绝启动）
├── models.go          # 四张表的 GORM 模型 + 嵌套响应结构
├── store.go           # SQLite（WAL）、快照替换、级联删除、同步水位
├── supabase.go        # PostgREST 客户端（读用 publishable，写用 secret）
├── sync.go            # 全量 / 增量同步 + 广播
├── sse.go             # Hub：订阅、扇出、慢客户端丢事件
├── handlers.go        # 读 / 写 / 登录 / 同步 / 健康检查
├── auth.go            # bcrypt 登录、JWT 签发与校验、登录限流
├── web.go             # go:embed 的 WebUI + SPA fallback
├── webdist/           # 构建期由 web/dist 覆盖（仓库里只有 .gitkeep）
└── tools/bcrypt/      # 生成 ADMIN_PASS_HASH 的小工具
```

## 环境变量

全部通过环境变量注入，**代码里没有默认值**（`LISTEN_ADDR` / `DB_PATH` 除外）。缺任何一个必需项，进程会打印缺失清单并退出。

| 变量 | 必需 | 说明 |
| --- | --- | --- |
| `SUPABASE_URL` | ✅ | `https://xxxx.supabase.co`，末尾不要带 `/` |
| `SUPABASE_PUBLISHABLE_KEY` | ✅ | 只用于读（同步任务） |
| `SUPABASE_SECRET_KEY` | ✅ | 只用于写，**泄露等于交出数据库** |
| `ADMIN_USER` | ✅ | WebUI 登录名 |
| `ADMIN_PASS_HASH` | ✅ | 密码的 bcrypt 哈希，不是明文 |
| `JWT_SECRET` | ✅ | ≥16 字符，建议 `openssl rand -hex 32` |
| `LISTEN_ADDR` | — | 默认 `127.0.0.1:8080`；直接对外暴露时才改成 `0.0.0.0:8080` |
| `DB_PATH` | — | 默认 `./data/ownerplans.db` |
| `CORS_ORIGINS` | — | 逗号分隔；WebUI 与 API 同源时留空 |

生成管理员密码哈希：

```bash
cd server
go run ./tools/bcrypt '你的管理员密码'
# 输出 $2a$12$... 直接粘到 .env 的 ADMIN_PASS_HASH
```

## 本地开发

```bash
# 0) 依赖：Go 1.25+、Node 22+
cd server

# 1) 准备环境变量
cp ../.env.example ../.env
# 编辑 ../.env：填 Supabase 三项 + ADMIN_USER / ADMIN_PASS_HASH / JWT_SECRET
set -a && source ../.env && set +a

# 2) 建表（只做一次）：Supabase Dashboard → SQL Editor 执行 ../supabase/schema.sql

# 3) 跑后端
go run .

# 4) 另开一个终端跑 WebUI（开发模式，带热更新与 /api 代理）
cd ../web && npm install && npm run dev   # http://localhost:5173
```

验证：

```bash
curl -s localhost:8080/healthz | jq
curl -s localhost:8080/api/projects | jq '.[0]'
curl -N localhost:8080/api/events        # 应立刻收到 ": connected"，之后每 15s 一行 ": ping"
```

## 构建

```bash
# 仓库根目录，一条命令搞定前端 + 嵌入 + 二进制
./build.sh

# 交叉编译其它架构
GOOS=linux GOARCH=arm64 ./build.sh
```

产物：`server/ownerplans-server`（静态链接、无 CGO 依赖，`-ldflags="-s -w"` 已裁剪符号）。

> `build.sh` 会先清空 `server/webdist/` 再复制 `web/dist/`。没有执行过前端构建时，`webdist` 只有 `.gitkeep`，此时直接打开首页会看到「WebUI 未构建」的提示，API 仍然可用。

## 宝塔面板部署

下面以 `/www/wwwroot/ownerplans` 为例，域名 `plans.example.com`。

### 1. 上传文件

```bash
mkdir -p /www/wwwroot/ownerplans/data
# 把 server/ownerplans-server 上传到该目录
chmod +x /www/wwwroot/ownerplans/ownerplans-server
chown -R www:www /www/wwwroot/ownerplans
```

### 2. 写 .env

```bash
cat > /www/wwwroot/ownerplans/.env <<'EOF'
SUPABASE_URL=https://xxxxxxxx.supabase.co
SUPABASE_PUBLISHABLE_KEY=sb_publishable_xxx
SUPABASE_SECRET_KEY=sb_secret_xxx
ADMIN_USER=admin
ADMIN_PASS_HASH=$2a$12$xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
JWT_SECRET=用 openssl rand -hex 32 生成
LISTEN_ADDR=127.0.0.1:8080
DB_PATH=./data/ownerplans.db
EOF

chmod 600 /www/wwwroot/ownerplans/.env
chown www:www /www/wwwroot/ownerplans/.env
```

> **只监听 127.0.0.1**，由 Nginx 反代对外；这样即使防火墙配错，8080 也不会直接暴露到公网。
> bcrypt 哈希里含 `$`，写进 shell heredoc 时用单引号 `<<'EOF'` 或直接编辑文件，别让 shell 展开变量。

### 3. systemd service

```ini
# /etc/systemd/system/ownerplans.service
[Unit]
Description=Owner Plans BFF
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=www
Group=www
WorkingDirectory=/www/wwwroot/ownerplans
EnvironmentFile=/www/wwwroot/ownerplans/.env
ExecStart=/www/wwwroot/ownerplans/ownerplans-server
Restart=always
RestartSec=3
LimitNOFILE=65535

# 最小权限：只允许写 data 目录
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true
ReadWritePaths=/www/wwwroot/ownerplans/data

[Install]
WantedBy=multi-user.target
```

```bash
systemctl daemon-reload
systemctl enable --now ownerplans
systemctl status ownerplans
journalctl -u ownerplans -f      # 看日志（JSON 格式，字段 time/level/msg）
```

### 4. Nginx 反向代理

宝塔里新建站点（纯静态即可，PHP 选「纯静态」），然后在 **设置 → 配置文件** 里替换成：

```nginx
server {
    listen 80;
    server_name plans.example.com;
    return 301 https://$host$request_uri;
}

server {
    listen 443 ssl http2;
    server_name plans.example.com;

    ssl_certificate     /www/server/panel/vhost/cert/plans.example.com/fullchain.pem;
    ssl_certificate_key /www/server/panel/vhost/cert/plans.example.com/privkey.pem;
    ssl_protocols       TLSv1.2 TLSv1.3;

    client_max_body_size 8m;

    # ⚠️ SSE 必须单独一段，且必须关掉缓冲
    location = /api/events {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Connection '';          # 清掉 upgrade 语义，保持长连接
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;

        proxy_buffering off;                     # 不缓冲，事件立即下发
        proxy_cache off;
        gzip off;
        proxy_read_timeout 3600s;                # 否则默认 60s 就断
        proxy_send_timeout 3600s;
        chunked_transfer_encoding off;
    }

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 60s;
    }
}
```

```bash
nginx -t && nginx -s reload
```

宝塔的「网站 → 反向代理」向导默认会生成 `proxy_buffering on;`，**必须手动改成 off**，否则前端会「每次刷新才看到新数据」，SSE 形同虚设。

### 5. HTTPS

宝塔 → 网站 → SSL → Let's Encrypt 申请，勾选「强制 HTTPS」。客户端 `API_BASE_URL` 用 `https://plans.example.com`。

### 6. 防火墙 / 安全组

- 只放行 80 / 443。
- 8080 **不要**在云安全组放行（本来也只监听 127.0.0.1）。
- 如果套了 CDN，记得给 `/api/events` 关掉缓冲/缓存（多数 CDN 默认会攒包）。

## API

| 方法 | 路径 | 鉴权 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/projects` | 公开 | 嵌套结构（项目 → 版本 → 变更 + Release），读 SQLite |
| GET | `/api/projects/:id` | 公开 | 单个项目 |
| GET | `/api/events` | 公开 | SSE：`event: update` + `data: {...}`，15s 心跳 |
| POST | `/api/auth/login` | 公开 | `{username,password}` → `{token,expires_at,user}` |
| POST | `/api/projects` | JWT | 创建项目 |
| PUT | `/api/projects/:id` | JWT | 更新项目 |
| DELETE | `/api/projects/:id` | JWT | 删除项目（Supabase 侧级联，本地同步级联） |
| POST/PUT/DELETE | `/api/versions`、`/api/changes`、`/api/releases` | JWT | 同上 |
| POST | `/api/admin/sync` | JWT | 手动触发全量同步 |
| GET | `/healthz` | 公开 | 进程状态、SSE 连接数、各表行数 |

写接口的顺序固定为：**先写 Supabase → 成功后再写 SQLite → 广播 SSE**。Supabase 报错时本地不会脏，客户端会收到 4xx/5xx。

## 同步语义与已知限制

- **增量**：每 30 秒拉一次 `updated_at > last_sync`，水位取「本轮开始抓取前」的时间，宁可重复也不漏。
- **删除**：物理删除不会改 `updated_at`，所以增量看不到。删除的收敛依赖：进程重启时的全量同步，或 WebUI 点击「立即同步」。
- **多实例**：`Hub` 是进程内的，多副本部署时 SSE 只覆盖本进程连接；SQLite 也不适合多写。**单实例部署**是当前设计前提。
- **首次启动**：先全量同步再对外服务；同步失败不阻塞启动（用旧缓存继续服务，日志里会有 `启动全量同步失败`）。

## 排障

| 现象 | 排查 |
| --- | --- |
| 启动即退出，日志 `缺少必需的环境变量` | `.env` 没被 systemd 读到：检查 `EnvironmentFile` 路径与权限 |
| `supabase ...: HTTP 401/403` | publishable key 错了，或该表 RLS 没给 anon 读权限 |
| 写接口 502，日志 `supabase 拒绝了写请求` | `SUPABASE_SECRET_KEY` 错误/过期 |
| 前端一直「暂无数据」 | `curl /healthz` 看 counts；为 0 说明同步失败，看 `journalctl` 里的 `请求 supabase 失败` |
| SSE 不推事件 | `curl -N https://域名/api/events` 看有没有 `: ping`；没有就是 Nginx 缓冲/超时问题 |
| 时间显示差 8 小时 | 数据库存的是 UTC，前端 `new Date()` 会按浏览器时区渲染；不要在后端手动 +8 |

升级：替换二进制 → `systemctl restart ownerplans`。SQLite 在 `data/` 下，重启不会丢缓存；出问题可回滚旧二进制（DB schema 由 AutoMigrate 前向兼容地加列，不会删列）。

备份：直接备份 `data/ownerplans.db`（WAL 模式下同时存在 `-wal`/`-shm`，`sqlite3 data.db ".backup"` 更稳妥），或者干脆跳过——缓存可以随时从 Supabase 重建。
