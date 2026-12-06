package main

import (
	"fmt"
	"os"
	"sort"
	"strings"
	"time"
)

// Config 全部来自环境变量。
// 凭据类配置（SUPABASE_* / ADMIN_* / JWT_SECRET）不设默认值，缺失就直接启动失败，
// 避免把空 key 带到生产、或在日志里暴露“看起来能用”的假配置。
type Config struct {
	SupabaseURL    string
	PublishableKey string
	SecretKey      string

	AdminUser     string
	AdminPassHash string
	JWTSecret     string

	ListenAddr   string
	DBPath       string
	SyncInterval time.Duration

	// 允许跨域的来源，逗号分隔；留空表示只允许同源（WebUI 由本服务自己托管）。
	AllowedOrigins []string
}

func LoadConfig() (*Config, error) {
	cfg := &Config{
		SupabaseURL:    strings.TrimRight(strings.TrimSpace(os.Getenv("SUPABASE_URL")), "/"),
		PublishableKey: strings.TrimSpace(os.Getenv("SUPABASE_PUBLISHABLE_KEY")),
		SecretKey:      strings.TrimSpace(os.Getenv("SUPABASE_SECRET_KEY")),
		AdminUser:      strings.TrimSpace(os.Getenv("ADMIN_USER")),
		AdminPassHash:  strings.TrimSpace(os.Getenv("ADMIN_PASS_HASH")),
		JWTSecret:      strings.TrimSpace(os.Getenv("JWT_SECRET")),
		ListenAddr:     strings.TrimSpace(os.Getenv("LISTEN_ADDR")),
		DBPath:         strings.TrimSpace(os.Getenv("DB_PATH")),
		SyncInterval:   30 * time.Second,
	}

	if cfg.ListenAddr == "" {
		cfg.ListenAddr = "127.0.0.1:8080"
	}
	if cfg.DBPath == "" {
		cfg.DBPath = "./data/ownerplans.db"
	}
	if raw := strings.TrimSpace(os.Getenv("CORS_ORIGINS")); raw != "" {
		for _, part := range strings.Split(raw, ",") {
			if p := strings.TrimSpace(part); p != "" {
				cfg.AllowedOrigins = append(cfg.AllowedOrigins, p)
			}
		}
	}

	var missing []string
	for name, value := range map[string]string{
		"SUPABASE_URL":             cfg.SupabaseURL,
		"SUPABASE_PUBLISHABLE_KEY": cfg.PublishableKey,
		"SUPABASE_SECRET_KEY":      cfg.SecretKey,
		"ADMIN_USER":               cfg.AdminUser,
		"ADMIN_PASS_HASH":          cfg.AdminPassHash,
		"JWT_SECRET":               cfg.JWTSecret,
	} {
		if value == "" {
			missing = append(missing, name)
		}
	}
	if len(missing) > 0 {
		// 排序保证报错信息稳定，便于排查
		sort.Strings(missing)
		return nil, fmt.Errorf("缺少必需的环境变量: %s（可参考仓库根目录的 .env.example）", strings.Join(missing, ", "))
	}

	if len(cfg.JWTSecret) < 16 {
		return nil, fmt.Errorf("JWT_SECRET 太短（至少 16 字符），建议 `openssl rand -hex 32` 生成")
	}
	if !strings.HasPrefix(cfg.AdminPassHash, "$2a$") &&
		!strings.HasPrefix(cfg.AdminPassHash, "$2b$") &&
		!strings.HasPrefix(cfg.AdminPassHash, "$2y$") {
		return nil, fmt.Errorf("ADMIN_PASS_HASH 必须是 bcrypt 哈希（形如 $2a$12$...），不是明文密码")
	}

	return cfg, nil
}
