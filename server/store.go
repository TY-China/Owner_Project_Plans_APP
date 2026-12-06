package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"time"

	"github.com/libtnb/sqlite"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
	"gorm.io/gorm/logger"
)

var ErrNotFound = errors.New("not found")

// Store 是本地 SQLite 缓存。所有对外读请求只打这里，不穿透 Supabase。
type Store struct {
	db *gorm.DB
}

func OpenStore(path string) (*Store, error) {
	if dir := filepath.Dir(path); dir != "" && dir != "." {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return nil, fmt.Errorf("创建数据目录 %s 失败: %w", dir, err)
		}
	}

	// _pragma=journal_mode(WAL) 是并发读写的关键；busy_timeout 避免同步任务与读请求互锁。
	dsn := path + "?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=foreign_keys(1)&_txlock=immediate"
	db, err := gorm.Open(sqlite.Open(dsn), &gorm.Config{
		Logger:  logger.Default.LogMode(logger.Warn),
		NowFunc: func() time.Time { return time.Now().UTC() },
	})
	if err != nil {
		return nil, fmt.Errorf("打开 SQLite 失败: %w", err)
	}

	if err := db.AutoMigrate(&Project{}, &Version{}, &ChangeItem{}, &Release{}, &SyncState{}); err != nil {
		return nil, fmt.Errorf("迁移表结构失败: %w", err)
	}

	return &Store{db: db}, nil
}

// ---------------- 读 ----------------

// ProjectsNested 一次性把四张表读进内存再组装，数据量在千级以内，比 N+1 查询快得多。
func (s *Store) ProjectsNested(ctx context.Context) ([]ProjectView, error) {
	var projects []Project
	if err := s.db.WithContext(ctx).Order("sort_order ASC, name ASC").Find(&projects).Error; err != nil {
		return nil, err
	}

	var versions []Version
	if err := s.db.WithContext(ctx).Order("released_at DESC").Find(&versions).Error; err != nil {
		return nil, err
	}

	var changes []ChangeItem
	if err := s.db.WithContext(ctx).Order("sort_order ASC").Find(&changes).Error; err != nil {
		return nil, err
	}

	var releases []Release
	if err := s.db.WithContext(ctx).Order("published_at DESC").Find(&releases).Error; err != nil {
		return nil, err
	}

	changesByVersion := make(map[string][]ChangeItem, len(changes))
	for _, item := range changes {
		changesByVersion[item.VersionID] = append(changesByVersion[item.VersionID], item)
	}
	releasesByVersion := make(map[string][]Release, len(releases))
	for _, rel := range releases {
		releasesByVersion[rel.VersionID] = append(releasesByVersion[rel.VersionID], rel)
	}
	versionsByProject := make(map[string][]VersionView, len(projects))
	for _, v := range versions {
		versionsByProject[v.ProjectID] = append(versionsByProject[v.ProjectID], VersionView{
			Version:  v,
			Changes:  nonNilChanges(changesByVersion[v.ID]),
			Releases: nonNilReleases(releasesByVersion[v.ID]),
		})
	}

	out := make([]ProjectView, 0, len(projects))
	for _, p := range projects {
		out = append(out, ProjectView{
			Project:  p,
			Versions: nonNilVersions(versionsByProject[p.ID]),
		})
	}
	return out, nil
}

func (s *Store) ProjectByID(ctx context.Context, id string) (ProjectView, error) {
	all, err := s.ProjectsNested(ctx)
	if err != nil {
		return ProjectView{}, err
	}
	for _, p := range all {
		if p.ID == id {
			return p, nil
		}
	}
	return ProjectView{}, ErrNotFound
}

func (s *Store) Counts(ctx context.Context) (projects, versions, changes, releases int64, err error) {
	if err = s.db.WithContext(ctx).Model(&Project{}).Count(&projects).Error; err != nil {
		return
	}
	if err = s.db.WithContext(ctx).Model(&Version{}).Count(&versions).Error; err != nil {
		return
	}
	if err = s.db.WithContext(ctx).Model(&ChangeItem{}).Count(&changes).Error; err != nil {
		return
	}
	err = s.db.WithContext(ctx).Model(&Release{}).Count(&releases).Error
	return
}

// ---------------- 增量写入 ----------------

func (s *Store) UpsertProjects(ctx context.Context, rows []Project) error {
	if len(rows) == 0 {
		return nil
	}
	return s.db.WithContext(ctx).Clauses(clause.OnConflict{UpdateAll: true}).CreateInBatches(rows, 100).Error
}

func (s *Store) UpsertVersions(ctx context.Context, rows []Version) error {
	if len(rows) == 0 {
		return nil
	}
	return s.db.WithContext(ctx).Clauses(clause.OnConflict{UpdateAll: true}).CreateInBatches(rows, 100).Error
}

func (s *Store) UpsertChangeItems(ctx context.Context, rows []ChangeItem) error {
	if len(rows) == 0 {
		return nil
	}
	return s.db.WithContext(ctx).Clauses(clause.OnConflict{UpdateAll: true}).CreateInBatches(rows, 100).Error
}

func (s *Store) UpsertReleases(ctx context.Context, rows []Release) error {
	if len(rows) == 0 {
		return nil
	}
	return s.db.WithContext(ctx).Clauses(clause.OnConflict{UpdateAll: true}).CreateInBatches(rows, 100).Error
}

// ReplaceSnapshot 用于全量同步：先 upsert 再删掉快照里不存在的行。
// 先写后删，避免同步过程中出现「空库窗口」让客户端读到空列表。
func (s *Store) ReplaceSnapshot(ctx context.Context, projects []Project, versions []Version, changes []ChangeItem, releases []Release) error {
	return s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		if err := upsertAll(tx, projects); err != nil {
			return err
		}
		if err := upsertAll(tx, versions); err != nil {
			return err
		}
		if err := upsertAll(tx, changes); err != nil {
			return err
		}
		if err := upsertAll(tx, releases); err != nil {
			return err
		}

		if err := prune(tx, &Project{}, idsOfProjects(projects)); err != nil {
			return err
		}
		if err := prune(tx, &Version{}, idsOfVersions(versions)); err != nil {
			return err
		}
		if err := prune(tx, &ChangeItem{}, idsOfChanges(changes)); err != nil {
			return err
		}
		return prune(tx, &Release{}, idsOfReleases(releases))
	})
}

func upsertAll[T any](tx *gorm.DB, rows []T) error {
	if len(rows) == 0 {
		return nil
	}
	return tx.Clauses(clause.OnConflict{UpdateAll: true}).CreateInBatches(rows, 100).Error
}

// prune 删除不在快照里的行；快照为空时整表清空（上游确实清库的情况）。
func prune(tx *gorm.DB, model any, keep []string) error {
	q := tx.Session(&gorm.Session{AllowGlobalUpdate: true})
	if len(keep) == 0 {
		return q.Delete(model).Error
	}
	return tx.Where("id NOT IN ?", keep).Delete(model).Error
}

// ---------------- 删除（供写 API 与级联清理用） ----------------

func (s *Store) DeleteProject(ctx context.Context, id string) error {
	return s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		if err := tx.Exec("DELETE FROM change_items WHERE version_id IN (SELECT id FROM versions WHERE project_id = ?)", id).Error; err != nil {
			return err
		}
		if err := tx.Exec("DELETE FROM releases WHERE version_id IN (SELECT id FROM versions WHERE project_id = ?)", id).Error; err != nil {
			return err
		}
		if err := tx.Where("project_id = ?", id).Delete(&Version{}).Error; err != nil {
			return err
		}
		return tx.Where("id = ?", id).Delete(&Project{}).Error
	})
}

func (s *Store) DeleteVersion(ctx context.Context, id string) error {
	return s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		if err := tx.Where("version_id = ?", id).Delete(&ChangeItem{}).Error; err != nil {
			return err
		}
		if err := tx.Where("version_id = ?", id).Delete(&Release{}).Error; err != nil {
			return err
		}
		return tx.Where("id = ?", id).Delete(&Version{}).Error
	})
}

func (s *Store) DeleteChangeItem(ctx context.Context, id string) error {
	return s.db.WithContext(ctx).Where("id = ?", id).Delete(&ChangeItem{}).Error
}

func (s *Store) DeleteRelease(ctx context.Context, id string) error {
	return s.db.WithContext(ctx).Where("id = ?", id).Delete(&Release{}).Error
}

// ---------------- 同步水位 ----------------

const lastSyncKey = "last_sync"

func (s *Store) LastSync(ctx context.Context) (time.Time, error) {
	var row SyncState
	err := s.db.WithContext(ctx).Where("key = ?", lastSyncKey).First(&row).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return time.Time{}, nil
	}
	if err != nil {
		return time.Time{}, err
	}
	t, err := time.Parse(time.RFC3339Nano, row.Value)
	if err != nil {
		return time.Time{}, nil // 水位坏了就当没有，下次走全量
	}
	return t, nil
}

func (s *Store) SetLastSync(ctx context.Context, t time.Time) error {
	row := SyncState{Key: lastSyncKey, Value: t.UTC().Format(time.RFC3339Nano)}
	return s.db.WithContext(ctx).Clauses(clause.OnConflict{UpdateAll: true}).Create(&row).Error
}

// ---------------- 小工具 ----------------

func nonNilChanges(v []ChangeItem) []ChangeItem {
	if v == nil {
		return []ChangeItem{}
	}
	return v
}

func nonNilReleases(v []Release) []Release {
	if v == nil {
		return []Release{}
	}
	return v
}

func nonNilVersions(v []VersionView) []VersionView {
	if v == nil {
		return []VersionView{}
	}
	return v
}

func idsOfProjects(rows []Project) []string {
	out := make([]string, 0, len(rows))
	for _, r := range rows {
		out = append(out, r.ID)
	}
	return out
}

func idsOfVersions(rows []Version) []string {
	out := make([]string, 0, len(rows))
	for _, r := range rows {
		out = append(out, r.ID)
	}
	return out
}

func idsOfChanges(rows []ChangeItem) []string {
	out := make([]string, 0, len(rows))
	for _, r := range rows {
		out = append(out, r.ID)
	}
	return out
}

func idsOfReleases(rows []Release) []string {
	out := make([]string, 0, len(rows))
	for _, r := range rows {
		out = append(out, r.ID)
	}
	return out
}
