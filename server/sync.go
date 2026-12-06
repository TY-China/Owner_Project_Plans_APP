package main

import (
	"context"
	"log/slog"
	"sync"
	"time"
)

// Syncer 负责「Supabase -> SQLite」这一条单向链路。
//
// 水位策略：每轮把「开始抓取之前」的时间戳记为 last_sync。
// 宁可多拉一轮（updated_at > last_sync 会重复拿到边界行），也不能漏掉
// 抓取过程中写进来的数据——upsert 是幂等的，重复无害，漏数据才是事故。
type Syncer struct {
	cfg   *Config
	store *Store
	supa  *SupaClient
	hub   *Hub

	mu sync.Mutex // 全量与增量互斥，避免两个事务交叉写 SQLite
}

func NewSyncer(cfg *Config, store *Store, supa *SupaClient, hub *Hub) *Syncer {
	return &Syncer{cfg: cfg, store: store, supa: supa, hub: hub}
}

// Full 全量同步：启动时跑一次，之后只能由管理员手动触发。
func (s *Syncer) Full(ctx context.Context) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.fullLocked(ctx)
}

func (s *Syncer) fullLocked(ctx context.Context) error {
	start := time.Now().UTC()

	projects, err := SelectAll[Project](ctx, s.supa, "projects", time.Time{})
	if err != nil {
		return err
	}
	versions, err := SelectAll[Version](ctx, s.supa, "versions", time.Time{})
	if err != nil {
		return err
	}
	changes, err := SelectAll[ChangeItem](ctx, s.supa, "change_items", time.Time{})
	if err != nil {
		return err
	}
	releases, err := SelectAll[Release](ctx, s.supa, "releases", time.Time{})
	if err != nil {
		return err
	}

	fillZeroTimes(projects, versions, changes, releases)

	if err := s.store.ReplaceSnapshot(ctx, projects, versions, changes, releases); err != nil {
		return err
	}
	if err := s.store.SetLastSync(ctx, start); err != nil {
		return err
	}

	counts := map[string]int{
		"projects":     len(projects),
		"versions":     len(versions),
		"change_items": len(changes),
		"releases":     len(releases),
	}
	slog.Info("全量同步完成", "counts", counts)
	s.hub.Broadcast([]string{"projects", "versions", "change_items", "releases"}, counts)
	return nil
}

// Incremental 增量同步：只拉 updated_at > last_sync 的行。
// 注意：物理删除无法通过 updated_at 感知，删除只会在下一轮全量同步时收敛。
func (s *Syncer) Incremental(ctx context.Context) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	last, err := s.store.LastSync(ctx)
	if err != nil {
		return err
	}
	if last.IsZero() {
		return s.fullLocked(ctx)
	}

	start := time.Now().UTC()

	projects, err := SelectAll[Project](ctx, s.supa, "projects", last)
	if err != nil {
		return err
	}
	versions, err := SelectAll[Version](ctx, s.supa, "versions", last)
	if err != nil {
		return err
	}
	changes, err := SelectAll[ChangeItem](ctx, s.supa, "change_items", last)
	if err != nil {
		return err
	}
	releases, err := SelectAll[Release](ctx, s.supa, "releases", last)
	if err != nil {
		return err
	}

	fillZeroTimes(projects, versions, changes, releases)

	if err := s.store.UpsertProjects(ctx, projects); err != nil {
		return err
	}
	if err := s.store.UpsertVersions(ctx, versions); err != nil {
		return err
	}
	if err := s.store.UpsertChangeItems(ctx, changes); err != nil {
		return err
	}
	if err := s.store.UpsertReleases(ctx, releases); err != nil {
		return err
	}
	if err := s.store.SetLastSync(ctx, start); err != nil {
		return err
	}

	counts := map[string]int{
		"projects":     len(projects),
		"versions":     len(versions),
		"change_items": len(changes),
		"releases":     len(releases),
	}
	if len(projects)+len(versions)+len(changes)+len(releases) == 0 {
		return nil // 没有变化就不打扰客户端
	}

	var tables []string
	if len(projects) > 0 {
		tables = append(tables, "projects")
	}
	if len(versions) > 0 {
		tables = append(tables, "versions")
	}
	if len(changes) > 0 {
		tables = append(tables, "change_items")
	}
	if len(releases) > 0 {
		tables = append(tables, "releases")
	}

	slog.Info("增量同步完成", "counts", counts)
	s.hub.Broadcast(tables, counts)
	return nil
}

// Run 每 interval 跑一次增量；单次失败只记日志，不退出循环。
func (s *Syncer) Run(ctx context.Context, interval time.Duration) {
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			if err := s.Incremental(ctx); err != nil {
				slog.Warn("增量同步失败", "err", err)
			}
		}
	}
}

// fillZeroTimes 兜底：Supabase 里 updated_at 若为 NULL，GORM 会解成零值，
// 直接写进 SQLite 会让水位判断失真，这里统一补成 released_at / now。
func fillZeroTimes(projects []Project, versions []Version, changes []ChangeItem, releases []Release) {
	now := time.Now().UTC()
	for i := range projects {
		if projects[i].UpdatedAt.IsZero() {
			projects[i].UpdatedAt = now
		}
	}
	for i := range versions {
		if versions[i].UpdatedAt.IsZero() {
			versions[i].UpdatedAt = versions[i].ReleasedAt
		}
		if versions[i].UpdatedAt.IsZero() {
			versions[i].UpdatedAt = now
		}
		if versions[i].ReleasedAt.IsZero() {
			versions[i].ReleasedAt = now
		}
	}
	for i := range changes {
		if changes[i].UpdatedAt.IsZero() {
			changes[i].UpdatedAt = now
		}
	}
	for i := range releases {
		if releases[i].UpdatedAt.IsZero() {
			releases[i].UpdatedAt = now
		}
	}
}
