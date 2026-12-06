package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/gin-gonic/gin"
)

type API struct {
	cfg     *Config
	store   *Store
	supa    *SupaClient
	hub     *Hub
	syncer  *Syncer
	limiter *loginLimiter
	started time.Time
}

func NewAPI(cfg *Config, store *Store, supa *SupaClient, hub *Hub, syncer *Syncer) *API {
	return &API{
		cfg:     cfg,
		store:   store,
		supa:    supa,
		hub:     hub,
		syncer:  syncer,
		limiter: newLoginLimiter(),
		started: time.Now(),
	}
}

func (a *API) Register(r *gin.Engine) {
	r.GET("/healthz", a.health)

	api := r.Group("/api")
	{
		// —— 公开读 ——
		api.GET("/projects", a.listProjects)
		api.GET("/projects/:id", a.getProject)
		api.GET("/events", a.events)

		// —— 登录 ——
		api.POST("/auth/login", a.handleLogin)

		// —— 需要 JWT 的写接口 ——
		authed := api.Group("", a.requireAuth())
		{
			authed.POST("/projects", a.createProject)
			authed.PUT("/projects/:id", a.updateProject)
			authed.DELETE("/projects/:id", a.deleteProject)

			authed.POST("/versions", a.createVersion)
			authed.PUT("/versions/:id", a.updateVersion)
			authed.DELETE("/versions/:id", a.deleteVersion)

			authed.POST("/changes", a.createChange)
			authed.PUT("/changes/:id", a.updateChange)
			authed.DELETE("/changes/:id", a.deleteChange)

			authed.POST("/releases", a.createRelease)
			authed.PUT("/releases/:id", a.updateRelease)
			authed.DELETE("/releases/:id", a.deleteRelease)

			authed.POST("/admin/sync", a.adminSync)
		}
	}
}

// ---------------- 读 ----------------

func (a *API) listProjects(c *gin.Context) {
	items, err := a.store.ProjectsNested(c.Request.Context())
	if err != nil {
		a.internal(c, "读取本地缓存失败", err)
		return
	}
	c.JSON(http.StatusOK, items)
}

func (a *API) getProject(c *gin.Context) {
	item, err := a.store.ProjectByID(c.Request.Context(), c.Param("id"))
	if errors.Is(err, ErrNotFound) {
		c.JSON(http.StatusNotFound, gin.H{"error": "项目不存在"})
		return
	}
	if err != nil {
		a.internal(c, "读取本地缓存失败", err)
		return
	}
	c.JSON(http.StatusOK, item)
}

func (a *API) health(c *gin.Context) {
	projects, versions, changes, releases, err := a.store.Counts(c.Request.Context())
	if err != nil {
		a.internal(c, "统计失败", err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"status":      "ok",
		"uptime_s":    int(time.Since(a.started).Seconds()),
		"sse_clients": a.hub.ClientCount(),
		"counts": gin.H{
			"projects":     projects,
			"versions":     versions,
			"change_items": changes,
			"releases":     releases,
		},
	})
}

// events 是 SSE 长连接：15 秒一次心跳注释行，数据变更时推 event: update。
func (a *API) events(c *gin.Context) {
	c.Header("Content-Type", "text/event-stream")
	c.Header("Cache-Control", "no-cache")
	c.Header("Connection", "keep-alive")
	// Nginx 必须关掉缓冲，否则事件会被攒在代理层
	c.Header("X-Accel-Buffering", "no")

	flusher, ok := c.Writer.(http.Flusher)
	if !ok {
		c.JSON(http.StatusInternalServerError, gin.H{"error": "当前 ResponseWriter 不支持流式输出"})
		return
	}

	ch, cancel := a.hub.Subscribe()
	defer cancel()

	fmt.Fprint(c.Writer, ": connected\n\n")
	flusher.Flush()

	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()

	ctx := c.Request.Context()
	for {
		select {
		case <-ctx.Done():
			return
		case msg, alive := <-ch:
			if !alive {
				return
			}
			fmt.Fprintf(c.Writer, "event: update\ndata: %s\n\n", msg)
			flusher.Flush()
		case <-heartbeat.C:
			fmt.Fprint(c.Writer, ": ping\n\n")
			flusher.Flush()
		}
	}
}

// ---------------- 写：projects ----------------

type projectPayload struct {
	Name        *string `json:"name"`
	Description *string `json:"description"`
	Status      *string `json:"status"`
	RepoURL     *string `json:"repo_url"`
	SortOrder   *int    `json:"sort_order"`
}

func (a *API) createProject(c *gin.Context) {
	var in projectPayload
	if !a.bind(c, &in) {
		return
	}
	if in.Name == nil || strings.TrimSpace(*in.Name) == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "name 不能为空"})
		return
	}

	payload := map[string]any{"name": strings.TrimSpace(*in.Name)}
	if in.Description != nil {
		payload["description"] = *in.Description
	}
	if in.Status != nil {
		if !validStatus(*in.Status) {
			c.JSON(http.StatusBadRequest, gin.H{"error": "status 只能是 active / maintaining / archived"})
			return
		}
		payload["status"] = *in.Status
	}
	if in.RepoURL != nil {
		payload["repo_url"] = nilIfBlank(*in.RepoURL)
	}
	if in.SortOrder != nil {
		payload["sort_order"] = *in.SortOrder
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Project
	if err := a.supa.Insert(ctx, "projects", payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.UpsertProjects(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"projects"}, map[string]int{"projects": len(rows)})

	row, _ := firstRow(rows)
	c.JSON(http.StatusCreated, row)
}

func (a *API) updateProject(c *gin.Context) {
	var in projectPayload
	if !a.bind(c, &in) {
		return
	}

	payload := map[string]any{}
	if in.Name != nil {
		if strings.TrimSpace(*in.Name) == "" {
			c.JSON(http.StatusBadRequest, gin.H{"error": "name 不能为空"})
			return
		}
		payload["name"] = strings.TrimSpace(*in.Name)
	}
	if in.Description != nil {
		payload["description"] = *in.Description
	}
	if in.Status != nil {
		if !validStatus(*in.Status) {
			c.JSON(http.StatusBadRequest, gin.H{"error": "status 只能是 active / maintaining / archived"})
			return
		}
		payload["status"] = *in.Status
	}
	if in.RepoURL != nil {
		payload["repo_url"] = nilIfBlank(*in.RepoURL)
	}
	if in.SortOrder != nil {
		payload["sort_order"] = *in.SortOrder
	}
	if len(payload) == 0 {
		c.JSON(http.StatusBadRequest, gin.H{"error": "没有需要更新的字段"})
		return
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Project
	if err := a.supa.Patch(ctx, "projects", c.Param("id"), payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	row, ok := firstRow(rows)
	if !ok {
		c.JSON(http.StatusNotFound, gin.H{"error": "项目不存在"})
		return
	}
	if err := a.store.UpsertProjects(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"projects"}, map[string]int{"projects": 1})
	c.JSON(http.StatusOK, row)
}

func (a *API) deleteProject(c *gin.Context) {
	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	if err := a.supa.Delete(ctx, "projects", c.Param("id")); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.DeleteProject(ctx, c.Param("id")); err != nil {
		a.internal(c, "清理本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"projects", "versions", "change_items", "releases"}, nil)
	c.Status(http.StatusNoContent)
}

// ---------------- 写：versions ----------------

type versionPayload struct {
	ProjectID  *string `json:"project_id"`
	Version    *string `json:"version"`
	ReleasedAt *string `json:"released_at"`
	Notes      *string `json:"notes"`
}

func (a *API) createVersion(c *gin.Context) {
	var in versionPayload
	if !a.bind(c, &in) {
		return
	}
	if in.ProjectID == nil || *in.ProjectID == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "project_id 不能为空"})
		return
	}
	if in.Version == nil || strings.TrimSpace(*in.Version) == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "version 不能为空"})
		return
	}

	payload := map[string]any{
		"project_id": *in.ProjectID,
		"version":    strings.TrimSpace(*in.Version),
	}
	if in.ReleasedAt != nil && *in.ReleasedAt != "" {
		payload["released_at"] = *in.ReleasedAt
	}
	if in.Notes != nil {
		payload["notes"] = nilIfBlank(*in.Notes)
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Version
	if err := a.supa.Insert(ctx, "versions", payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.UpsertVersions(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"versions"}, map[string]int{"versions": len(rows)})

	row, _ := firstRow(rows)
	c.JSON(http.StatusCreated, row)
}

func (a *API) updateVersion(c *gin.Context) {
	var in versionPayload
	if !a.bind(c, &in) {
		return
	}

	payload := map[string]any{}
	if in.ProjectID != nil {
		payload["project_id"] = *in.ProjectID
	}
	if in.Version != nil {
		if strings.TrimSpace(*in.Version) == "" {
			c.JSON(http.StatusBadRequest, gin.H{"error": "version 不能为空"})
			return
		}
		payload["version"] = strings.TrimSpace(*in.Version)
	}
	if in.ReleasedAt != nil && *in.ReleasedAt != "" {
		payload["released_at"] = *in.ReleasedAt
	}
	if in.Notes != nil {
		payload["notes"] = nilIfBlank(*in.Notes)
	}
	if len(payload) == 0 {
		c.JSON(http.StatusBadRequest, gin.H{"error": "没有需要更新的字段"})
		return
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Version
	if err := a.supa.Patch(ctx, "versions", c.Param("id"), payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	row, ok := firstRow(rows)
	if !ok {
		c.JSON(http.StatusNotFound, gin.H{"error": "版本不存在"})
		return
	}
	if err := a.store.UpsertVersions(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"versions"}, map[string]int{"versions": 1})
	c.JSON(http.StatusOK, row)
}

func (a *API) deleteVersion(c *gin.Context) {
	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	if err := a.supa.Delete(ctx, "versions", c.Param("id")); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.DeleteVersion(ctx, c.Param("id")); err != nil {
		a.internal(c, "清理本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"versions", "change_items", "releases"}, nil)
	c.Status(http.StatusNoContent)
}

// ---------------- 写：change_items ----------------

type changePayload struct {
	VersionID *string `json:"version_id"`
	Type      *string `json:"type"`
	Content   *string `json:"content"`
	SortOrder *int    `json:"sort_order"`
}

func (a *API) createChange(c *gin.Context) {
	var in changePayload
	if !a.bind(c, &in) {
		return
	}
	if in.VersionID == nil || *in.VersionID == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "version_id 不能为空"})
		return
	}
	if in.Type == nil || !validChangeType(*in.Type) {
		c.JSON(http.StatusBadRequest, gin.H{"error": "type 只能是 added / changed / fixed / removed"})
		return
	}
	if in.Content == nil || strings.TrimSpace(*in.Content) == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "content 不能为空"})
		return
	}

	payload := map[string]any{
		"version_id": *in.VersionID,
		"type":       *in.Type,
		"content":    strings.TrimSpace(*in.Content),
	}
	if in.SortOrder != nil {
		payload["sort_order"] = *in.SortOrder
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []ChangeItem
	if err := a.supa.Insert(ctx, "change_items", payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.UpsertChangeItems(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"change_items"}, map[string]int{"change_items": len(rows)})

	row, _ := firstRow(rows)
	c.JSON(http.StatusCreated, row)
}

func (a *API) updateChange(c *gin.Context) {
	var in changePayload
	if !a.bind(c, &in) {
		return
	}

	payload := map[string]any{}
	if in.VersionID != nil {
		payload["version_id"] = *in.VersionID
	}
	if in.Type != nil {
		if !validChangeType(*in.Type) {
			c.JSON(http.StatusBadRequest, gin.H{"error": "type 只能是 added / changed / fixed / removed"})
			return
		}
		payload["type"] = *in.Type
	}
	if in.Content != nil {
		if strings.TrimSpace(*in.Content) == "" {
			c.JSON(http.StatusBadRequest, gin.H{"error": "content 不能为空"})
			return
		}
		payload["content"] = strings.TrimSpace(*in.Content)
	}
	if in.SortOrder != nil {
		payload["sort_order"] = *in.SortOrder
	}
	if len(payload) == 0 {
		c.JSON(http.StatusBadRequest, gin.H{"error": "没有需要更新的字段"})
		return
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []ChangeItem
	if err := a.supa.Patch(ctx, "change_items", c.Param("id"), payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	row, ok := firstRow(rows)
	if !ok {
		c.JSON(http.StatusNotFound, gin.H{"error": "变更条目不存在"})
		return
	}
	if err := a.store.UpsertChangeItems(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"change_items"}, map[string]int{"change_items": 1})
	c.JSON(http.StatusOK, row)
}

func (a *API) deleteChange(c *gin.Context) {
	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	if err := a.supa.Delete(ctx, "change_items", c.Param("id")); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.DeleteChangeItem(ctx, c.Param("id")); err != nil {
		a.internal(c, "清理本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"change_items"}, nil)
	c.Status(http.StatusNoContent)
}

// ---------------- 写：releases ----------------

type releasePayload struct {
	VersionID   *string `json:"version_id"`
	Platform    *string `json:"platform"`
	URL         *string `json:"url"`
	SizeBytes   *int64  `json:"size_bytes"`
	Notes       *string `json:"notes"`
	PublishedAt *string `json:"published_at"`
}

func (a *API) createRelease(c *gin.Context) {
	var in releasePayload
	if !a.bind(c, &in) {
		return
	}
	if in.VersionID == nil || *in.VersionID == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "version_id 不能为空"})
		return
	}
	if in.URL == nil || strings.TrimSpace(*in.URL) == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "url 不能为空"})
		return
	}

	payload := map[string]any{
		"version_id": *in.VersionID,
		"url":        strings.TrimSpace(*in.URL),
		"platform":   "android",
	}
	if in.Platform != nil && strings.TrimSpace(*in.Platform) != "" {
		payload["platform"] = strings.TrimSpace(*in.Platform)
	}
	if in.SizeBytes != nil {
		payload["size_bytes"] = *in.SizeBytes
	}
	if in.Notes != nil {
		payload["notes"] = nilIfBlank(*in.Notes)
	}
	if in.PublishedAt != nil && *in.PublishedAt != "" {
		payload["published_at"] = *in.PublishedAt
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Release
	if err := a.supa.Insert(ctx, "releases", payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.UpsertReleases(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"releases"}, map[string]int{"releases": len(rows)})

	row, _ := firstRow(rows)
	c.JSON(http.StatusCreated, row)
}

func (a *API) updateRelease(c *gin.Context) {
	var in releasePayload
	if !a.bind(c, &in) {
		return
	}

	payload := map[string]any{}
	if in.VersionID != nil {
		payload["version_id"] = *in.VersionID
	}
	if in.Platform != nil {
		payload["platform"] = strings.TrimSpace(*in.Platform)
	}
	if in.URL != nil {
		if strings.TrimSpace(*in.URL) == "" {
			c.JSON(http.StatusBadRequest, gin.H{"error": "url 不能为空"})
			return
		}
		payload["url"] = strings.TrimSpace(*in.URL)
	}
	if in.SizeBytes != nil {
		payload["size_bytes"] = *in.SizeBytes
	}
	if in.Notes != nil {
		payload["notes"] = nilIfBlank(*in.Notes)
	}
	if in.PublishedAt != nil && *in.PublishedAt != "" {
		payload["published_at"] = *in.PublishedAt
	}
	if len(payload) == 0 {
		c.JSON(http.StatusBadRequest, gin.H{"error": "没有需要更新的字段"})
		return
	}

	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	var rows []Release
	if err := a.supa.Patch(ctx, "releases", c.Param("id"), payload, &rows); err != nil {
		a.upstream(c, err)
		return
	}
	row, ok := firstRow(rows)
	if !ok {
		c.JSON(http.StatusNotFound, gin.H{"error": "Release 不存在"})
		return
	}
	if err := a.store.UpsertReleases(ctx, rows); err != nil {
		a.internal(c, "写本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"releases"}, map[string]int{"releases": 1})
	c.JSON(http.StatusOK, row)
}

func (a *API) deleteRelease(c *gin.Context) {
	ctx, cancel := context.WithTimeout(c.Request.Context(), 15*time.Second)
	defer cancel()

	if err := a.supa.Delete(ctx, "releases", c.Param("id")); err != nil {
		a.upstream(c, err)
		return
	}
	if err := a.store.DeleteRelease(ctx, c.Param("id")); err != nil {
		a.internal(c, "清理本地缓存失败", err)
		return
	}
	a.hub.Broadcast([]string{"releases"}, nil)
	c.Status(http.StatusNoContent)
}

// ---------------- 管理 ----------------

func (a *API) adminSync(c *gin.Context) {
	ctx, cancel := context.WithTimeout(c.Request.Context(), 60*time.Second)
	defer cancel()

	if err := a.syncer.Full(ctx); err != nil {
		a.upstream(c, err)
		return
	}
	projects, versions, changes, releases, err := a.store.Counts(ctx)
	if err != nil {
		a.internal(c, "统计失败", err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"status": "synced",
		"counts": gin.H{
			"projects":     projects,
			"versions":     versions,
			"change_items": changes,
			"releases":     releases,
		},
	})
}

// ---------------- 工具 ----------------

func (a *API) bind(c *gin.Context, dst any) bool {
	if err := c.ShouldBindJSON(dst); err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"error": "请求体不是合法 JSON: " + err.Error()})
		return false
	}
	return true
}

func (a *API) internal(c *gin.Context, msg string, err error) {
	slog.Error(msg, "err", err, "path", c.FullPath())
	c.JSON(http.StatusInternalServerError, gin.H{"error": msg})
}

// upstream 把 Supabase 的 4xx 原样透出（便于 WebUI 提示「列不存在 / 违反约束」），
// 5xx 一律收敛成 502，避免把上游实现细节暴露给客户端。
func (a *API) upstream(c *gin.Context, err error) {
	var se *SupaError
	if errors.As(err, &se) {
		switch se.Status {
		case http.StatusNotFound:
			c.JSON(http.StatusNotFound, gin.H{"error": "上游数据不存在"})
			return
		case http.StatusConflict:
			c.JSON(http.StatusConflict, gin.H{"error": "违反唯一约束或外键约束", "detail": se.Body})
			return
		case http.StatusBadRequest, http.StatusUnprocessableEntity:
			c.JSON(http.StatusBadRequest, gin.H{"error": "上游拒绝了请求", "detail": se.Body})
			return
		case http.StatusUnauthorized, http.StatusForbidden:
			slog.Error("supabase 拒绝了写请求（检查 SUPABASE_SECRET_KEY 与 RLS 策略）", "err", se)
			c.JSON(http.StatusBadGateway, gin.H{"error": "后端凭据或权限配置有误"})
			return
		}
	}
	slog.Error("上游请求失败", "err", err)
	c.JSON(http.StatusBadGateway, gin.H{"error": "上游服务不可用"})
}

func validStatus(s string) bool {
	switch s {
	case "active", "maintaining", "archived":
		return true
	default:
		return false
	}
}

func validChangeType(s string) bool {
	switch s {
	case "added", "changed", "fixed", "removed":
		return true
	default:
		return false
	}
}

func nilIfBlank(s string) any {
	if strings.TrimSpace(s) == "" {
		return nil
	}
	return s
}
