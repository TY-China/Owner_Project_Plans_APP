package main

import "time"

// 四张表与 Supabase 一一对应，列名 / json tag 与 Android 端 DTO 严格一致（snake_case）。
//
// 关于 UpdatedAt：GORM 默认会在 Save 时把 UpdatedAt 刷成当前时间，这里显式
// autoUpdateTime:false —— 本地缓存必须保留 Supabase 行里的真实 updated_at，
// 否则增量同步的 last_sync 水位会被本地写入污染。

type Project struct {
	ID          string    `gorm:"column:id;primaryKey;type:text" json:"id"`
	Name        string    `gorm:"column:name;type:text;not null" json:"name"`
	Description string    `gorm:"column:description;type:text" json:"description"`
	Status      string    `gorm:"column:status;type:text" json:"status"`
	RepoURL     *string   `gorm:"column:repo_url;type:text" json:"repo_url"`
	SortOrder   int       `gorm:"column:sort_order" json:"sort_order"`
	UpdatedAt   time.Time `gorm:"column:updated_at;autoUpdateTime:false" json:"updated_at"`
}

type Version struct {
	ID         string    `gorm:"column:id;primaryKey;type:text" json:"id"`
	ProjectID  string    `gorm:"column:project_id;type:text;index" json:"project_id"`
	Version    string    `gorm:"column:version;type:text" json:"version"`
	ReleasedAt time.Time `gorm:"column:released_at;autoUpdateTime:false" json:"released_at"`
	Notes      *string   `gorm:"column:notes;type:text" json:"notes"`
	UpdatedAt  time.Time `gorm:"column:updated_at;autoUpdateTime:false" json:"updated_at"`
}

type ChangeItem struct {
	ID        string    `gorm:"column:id;primaryKey;type:text" json:"id"`
	VersionID string    `gorm:"column:version_id;type:text;index" json:"version_id"`
	Type      string    `gorm:"column:type;type:text" json:"type"`
	Content   string    `gorm:"column:content;type:text" json:"content"`
	SortOrder int       `gorm:"column:sort_order" json:"sort_order"`
	UpdatedAt time.Time `gorm:"column:updated_at;autoUpdateTime:false" json:"updated_at"`
}

// Release 对应 supabase/schema.sql 里的 public.releases。
// TODO: 确认 API —— 如果线上 releases 表还多出字段（例如 checksum / channel），
// 在这里补列并同步 schema.sql，Android 侧不需要改（DTO 开了 ignoreUnknownKeys）。
type Release struct {
	ID          string     `gorm:"column:id;primaryKey;type:text" json:"id"`
	VersionID   string     `gorm:"column:version_id;type:text;index" json:"version_id"`
	Platform    string     `gorm:"column:platform;type:text" json:"platform"`
	URL         string     `gorm:"column:url;type:text" json:"url"`
	SizeBytes   int64      `gorm:"column:size_bytes" json:"size_bytes"`
	Notes       *string    `gorm:"column:notes;type:text" json:"notes"`
	PublishedAt *time.Time `gorm:"column:published_at;autoUpdateTime:false" json:"published_at"`
	UpdatedAt   time.Time  `gorm:"column:updated_at;autoUpdateTime:false" json:"updated_at"`
}

// SyncState 存增量水位（last_sync），单行 key/value，避免再引一张配置表。
type SyncState struct {
	Key   string `gorm:"column:key;primaryKey;type:text" json:"key"`
	Value string `gorm:"column:value;type:text" json:"value"`
}

func (SyncState) TableName() string { return "sync_state" }

// ---------------- 读 API 的嵌套响应 ----------------

// ProjectView 是 GET /api/projects 的元素：项目本体 + 按 released_at 倒序的版本。
type ProjectView struct {
	Project
	Versions []VersionView `json:"versions"`
}

// VersionView 是一个版本 + 它下面的变更条目与 Release。
type VersionView struct {
	Version
	Changes  []ChangeItem `json:"changes"`
	Releases []Release    `json:"releases"`
}
