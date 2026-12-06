package main

import (
	"embed"
	"io/fs"
	"log/slog"
	"net/http"
	"path"
	"strings"

	"github.com/gin-gonic/gin"
)

// build.sh 会把 web/dist/ 复制到 server/webdist/，再由这里嵌进二进制。
// 仓库里预置了一个占位 index.html，保证「没跑过 npm build」时 go build 也能过。
//
//go:embed all:webdist
var embeddedWeb embed.FS

func registerWebUI(r *gin.Engine) {
	sub, err := fs.Sub(embeddedWeb, "webdist")
	if err != nil {
		slog.Error("嵌入的 webdist 不可用", "err", err)
		return
	}
	fileServer := http.FileServer(http.FS(sub))

	// SPA fallback：非 /api/* 的路径一律交给前端路由，找不到实体文件就回 index.html。
	r.NoRoute(func(c *gin.Context) {
		reqPath := c.Request.URL.Path
		if strings.HasPrefix(reqPath, "/api/") || reqPath == "/healthz" {
			c.JSON(http.StatusNotFound, gin.H{"error": "not found"})
			return
		}

		clean := strings.TrimPrefix(path.Clean(reqPath), "/")
		if clean == "" || clean == "." {
			serveIndex(c, sub)
			return
		}
		if _, statErr := fs.Stat(sub, clean); statErr != nil {
			serveIndex(c, sub)
			return
		}

		// Vite 产物带内容哈希，可以放心长缓存；index.html 必须每次回源。
		if strings.HasPrefix(clean, "assets/") {
			c.Header("Cache-Control", "public, max-age=31536000, immutable")
		}
		c.Request.URL.Path = "/" + clean
		fileServer.ServeHTTP(c.Writer, c.Request)
	})
}

func serveIndex(c *gin.Context, sub fs.FS) {
	raw, err := fs.ReadFile(sub, "index.html")
	if err != nil {
		c.String(http.StatusServiceUnavailable, "WebUI 未构建：请在仓库根目录执行 ./build.sh（或 cd web && npm run build）")
		return
	}
	c.Header("Cache-Control", "no-cache")
	c.Data(http.StatusOK, "text/html; charset=utf-8", raw)
}
