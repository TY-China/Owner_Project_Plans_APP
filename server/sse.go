package main

import (
	"encoding/json"
	"sync"
	"time"
)

// Event 是推给 SSE 客户端的数据体：
//
//	event: update
//	data: {"type":"update","tables":["projects","versions"],"counts":{"projects":1},"at":"..."}
//
// Android 端只关心「收到 update 就刷新」，tables/counts 留给 WebUI 做轻量提示。
type Event struct {
	Type   string         `json:"type"`
	Tables []string       `json:"tables,omitempty"`
	Counts map[string]int `json:"counts,omitempty"`
	At     time.Time      `json:"at"`
}

// Hub 是最简的扇出实现：一个进程内 map + 每客户端一个带缓冲的 channel。
// 慢客户端积压时直接丢事件（客户端本来就会在收到下一条时全量刷新，不会漏数据）。
type Hub struct {
	mu      sync.RWMutex
	clients map[chan []byte]struct{}
}

func NewHub() *Hub {
	return &Hub{clients: make(map[chan []byte]struct{})}
}

func (h *Hub) Subscribe() (<-chan []byte, func()) {
	ch := make(chan []byte, 8)
	h.mu.Lock()
	h.clients[ch] = struct{}{}
	h.mu.Unlock()

	cancel := func() {
		h.mu.Lock()
		if _, ok := h.clients[ch]; ok {
			delete(h.clients, ch)
			close(ch)
		}
		h.mu.Unlock()
	}
	return ch, cancel
}

func (h *Hub) Broadcast(tables []string, counts map[string]int) {
	payload, err := json.Marshal(Event{
		Type:   "update",
		Tables: tables,
		Counts: counts,
		At:     time.Now().UTC(),
	})
	if err != nil {
		return
	}

	h.mu.RLock()
	defer h.mu.RUnlock()
	for ch := range h.clients {
		select {
		case ch <- payload:
		default: // 缓冲满了就丢，避免同步协程被慢客户端拖住
		}
	}
}

func (h *Hub) ClientCount() int {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return len(h.clients)
}
