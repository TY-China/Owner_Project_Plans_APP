#!/usr/bin/env bash
# 一键构建：WebUI -> 塞进 server/webdist -> 编译静态链接的 Linux 二进制
#
# 用法：
#   ./build.sh              # 默认 linux/amd64
#   GOOS=linux GOARCH=arm64 ./build.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

GOOS="${GOOS:-linux}"
GOARCH="${GOARCH:-amd64}"
OUT="${OUT:-server/ownerplans-server}"

echo "==> [1/3] 构建 WebUI（web/dist）"
cd "$ROOT/web"
if [ -f package-lock.json ]; then
  npm ci --no-audit --no-fund
else
  npm install --no-audit --no-fund
fi
npm run build

echo "==> [2/3] 复制 dist 到 server/webdist"
rm -rf "$ROOT/server/webdist"
mkdir -p "$ROOT/server/webdist"
cp -R "$ROOT/web/dist/." "$ROOT/server/webdist/"
# .gitkeep 保证干净 clone 里也保留 webdist 目录，否则 //go:embed all:webdist 会编译失败
touch "$ROOT/server/webdist/.gitkeep"

echo "==> [3/3] 编译 Go 二进制（CGO_ENABLED=0 ${GOOS}/${GOARCH}）"
cd "$ROOT/server"
CGO_ENABLED=0 GOOS="$GOOS" GOARCH="$GOARCH" \
  go build -trimpath -ldflags="-s -w" -o "$ROOT/$OUT" .

echo
echo "完成：$ROOT/$OUT"
ls -lh "$ROOT/$OUT"
echo
echo "提示：部署前先在目标机器准备 .env（参考 .env.example），并确保 webdist 已随二进制一起打包。"
