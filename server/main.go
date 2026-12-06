package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/gin-gonic/gin"
)

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo})))

	cfg, err := LoadConfig()
	if err != nil {
		slog.Error("配置错误", "err", err)
		os.Exit(1)
	}

	store, err := OpenStore(cfg.DBPath)
	if err != nil {
		slog.Error("初始化本地缓存失败", "err", err)
		os.Exit(1)
	}
	slog.Info("SQLite 缓存就绪", "path", cfg.DBPath)

	supa := NewSupaClient(cfg)
	hub := NewHub()
	syncer := NewSyncer(cfg, store, supa, hub)
	api := NewAPI(cfg, store, supa, hub, syncer)

	gin.SetMode(gin.ReleaseMode)
	router := gin.New()
	router.Use(gin.Recovery(), requestLogger(), corsMiddleware(cfg.AllowedOrigins))
	router.MaxMultipartMemory = 8 << 20

	api.Register(router)
	registerWebUI(router)

	srv := &http.Server{
		Addr:    cfg.ListenAddr,
		Handler: router,
		// SSE 是长连接，WriteTimeout 必须为 0，否则 15 秒后会被强制断开。
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	// 启动即全量同步；失败不阻塞进程（继续用上一次的 SQLite 缓存对外服务）。
	go func() {
		startCtx, cancel := context.WithTimeout(ctx, 90*time.Second)
		defer cancel()
		if err := syncer.Full(startCtx); err != nil {
			slog.Warn("启动全量同步失败，先用本地缓存提供服务", "err", err)
		}
	}()

	go syncer.Run(ctx, cfg.SyncInterval)
	go func() {
		slog.Info("HTTP 服务启动", "addr", cfg.ListenAddr, "sync_interval", cfg.SyncInterval.String())
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			slog.Error("HTTP 服务异常退出", "err", err)
			stop()
		}
	}()

	<-ctx.Done()
	slog.Info("收到退出信号，开始优雅关闭")

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		slog.Warn("优雅关闭超时", "err", err)
	}
	slog.Info("已退出")
}

func requestLogger() gin.HandlerFunc {
	return func(c *gin.Context) {
		start := time.Now()
		c.Next()

		// SSE 的耗时就是连接存活时长，单独标注一下，免得误判成慢请求
		if c.Request.URL.Path == "/api/events" {
			return
		}
		slog.Info("http",
			"method", c.Request.Method,
			"path", c.Request.URL.Path,
			"status", c.Writer.Status(),
			"duration_ms", time.Since(start).Milliseconds(),
			"ip", c.ClientIP(),
		)
	}
}

// corsMiddleware 默认不加任何 CORS 头（WebUI 与 API 同源）。
// 只有显式配置 CORS_ORIGINS 时才放行，避免无意中把管理接口暴露给任意站点。
func corsMiddleware(origins []string) gin.HandlerFunc {
	allowed := make(map[string]struct{}, len(origins))
	for _, o := range origins {
		allowed[o] = struct{}{}
	}

	return func(c *gin.Context) {
		origin := c.GetHeader("Origin")
		if origin != "" {
			if _, ok := allowed[origin]; ok {
				c.Header("Access-Control-Allow-Origin", origin)
				c.Header("Vary", "Origin")
				c.Header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
				c.Header("Access-Control-Allow-Headers", "Authorization, Content-Type")
				c.Header("Access-Control-Max-Age", "600")
			}
		}
		if c.Request.Method == http.MethodOptions {
			c.AbortWithStatus(http.StatusNoContent)
			return
		}
		c.Next()
	}
}
