package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// SupaClient 只做一件事：用 PostgREST 的 REST 接口读写 Supabase。
// 不引 postgrest-go，标准库足够，也少一层版本耦合。
//
// 两把钥匙的分工：
//   - publishable key：只用于「读」，同步任务全量/增量拉取；
//   - secret key：只用于「写」，只在写 API 里出现，永远不返回给客户端。
//
// TODO: 确认 API —— Supabase 新版 API Key（sb_publishable_ / sb_secret_）通过
// apikey 头传递；如果项目仍在使用旧版 anon / service_role JWT，
// 这两把 key 的用法完全一致，无需改代码。
type SupaClient struct {
	baseURL        string
	publishableKey string
	secretKey      string
	http           *http.Client
}

func NewSupaClient(cfg *Config) *SupaClient {
	return &SupaClient{
		baseURL:        cfg.SupabaseURL,
		publishableKey: cfg.PublishableKey,
		secretKey:      cfg.SecretKey,
		http: &http.Client{
			Timeout: 30 * time.Second,
			Transport: &http.Transport{
				MaxIdleConns:        32,
				MaxIdleConnsPerHost: 16,
				IdleConnTimeout:     90 * time.Second,
			},
		},
	}
}

// SupaError 带上状态码和响应体片段，方便定位 RLS / 列名错误。
type SupaError struct {
	Status int
	Body   string
	Table  string
	Op     string
}

func (e *SupaError) Error() string {
	body := e.Body
	if len(body) > 500 {
		body = body[:500] + "..."
	}
	return fmt.Sprintf("supabase %s %s: HTTP %d: %s", e.Op, e.Table, e.Status, body)
}

const supaPageSize = 1000

// SelectAll 分页拉全量。since 非零时追加 updated_at=gt.<since> 做增量。
func SelectAll[T any](ctx context.Context, c *SupaClient, table string, since time.Time) ([]T, error) {
	var all []T
	for offset := 0; ; offset += supaPageSize {
		q := url.Values{}
		q.Set("select", "*")
		q.Set("limit", strconv.Itoa(supaPageSize))
		q.Set("offset", strconv.Itoa(offset))
		q.Set("order", "updated_at.asc")
		if !since.IsZero() {
			q.Set("updated_at", "gt."+since.UTC().Format(time.RFC3339Nano))
		}

		var page []T
		if err := c.do(ctx, http.MethodGet, table, q, nil, &page); err != nil {
			return nil, err
		}
		all = append(all, page...)
		if len(page) < supaPageSize {
			return all, nil
		}
	}
}

// Insert 写入一行，返回数据库里真正的行（含默认值、id、updated_at）。
func (c *SupaClient) Insert(ctx context.Context, table string, payload map[string]any, dst any) error {
	q := url.Values{}
	q.Set("select", "*")
	return c.do(ctx, http.MethodPost, table, q, payload, dst)
}

// Patch 按主键更新一行。
func (c *SupaClient) Patch(ctx context.Context, table, id string, payload map[string]any, dst any) error {
	q := url.Values{}
	q.Set("id", "eq."+id)
	q.Set("select", "*")
	return c.do(ctx, http.MethodPatch, table, q, payload, dst)
}

// Delete 按主键删除一行（PostgREST 返回 204，无响应体）。
func (c *SupaClient) Delete(ctx context.Context, table, id string) error {
	q := url.Values{}
	q.Set("id", "eq."+id)
	return c.do(ctx, http.MethodDelete, table, q, nil, nil)
}

func (c *SupaClient) do(ctx context.Context, method, table string, q url.Values, body any, dst any) error {
	endpoint := fmt.Sprintf("%s/rest/v1/%s?%s", c.baseURL, table, q.Encode())

	var reader io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			return fmt.Errorf("序列化 %s 请求体失败: %w", table, err)
		}
		reader = bytes.NewReader(raw)
	}

	req, err := http.NewRequestWithContext(ctx, method, endpoint, reader)
	if err != nil {
		return err
	}

	// 读用 publishable，写用 secret：写操作必须带上能绕过 RLS 的钥匙。
	key := c.publishableKey
	if method != http.MethodGet {
		key = c.secretKey
	}
	req.Header.Set("apikey", key)
	req.Header.Set("Authorization", "Bearer "+key)
	req.Header.Set("Accept", "application/json")
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if method != http.MethodGet && method != http.MethodDelete {
		req.Header.Set("Prefer", "return=representation")
	}

	resp, err := c.http.Do(req)
	if err != nil {
		return fmt.Errorf("请求 supabase %s 失败: %w", table, err)
	}
	defer resp.Body.Close()

	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return &SupaError{Status: resp.StatusCode, Body: strings.TrimSpace(string(raw)), Table: table, Op: method}
	}

	if dst == nil || len(bytes.TrimSpace(raw)) == 0 {
		return nil
	}
	if err := json.Unmarshal(raw, dst); err != nil {
		return fmt.Errorf("解析 supabase %s 响应失败: %w", table, err)
	}
	return nil
}

// firstRow 把 PostgREST 返回的数组解成单个对象，写入接口都用得上。
func firstRow[T any](rows []T) (T, bool) {
	if len(rows) == 0 {
		var zero T
		return zero, false
	}
	return rows[0], true
}
