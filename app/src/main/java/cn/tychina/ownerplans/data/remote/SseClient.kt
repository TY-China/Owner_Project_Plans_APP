package cn.tychina.ownerplans.data.remote

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * 订阅 Go 后端的 `GET /api/events`（SSE）。
 *
 * 协议：服务端数据变化时推 `event: update` + `data: {...}`，每 15 秒发一行 `: ping` 心跳。
 * 客户端不解析 data 内容——收到 update 就整体刷新一次 `/api/projects`，
 * 这样后端可以随意扩展事件体，而不用同步升级客户端。
 *
 * 断线重连：1s → 2s → 4s … 封顶 60s，带 0~500ms 抖动，避免服务重启时所有客户端同时打过来。
 */
class SseClient(
    private val api: ApiClient,
    private val scope: CoroutineScope,
    private val onUpdate: () -> Unit,
) {

    private val factory = EventSources.createFactory(api.okHttpClient())
    private val started = AtomicBoolean(false)
    private val reconnecting = AtomicBoolean(false)

    @Volatile
    private var source: EventSource? = null

    @Volatile
    private var attempt = 0

    fun start() {
        if (!started.compareAndSet(false, true)) return
        attempt = 0
        connect()
    }

    fun stop() {
        started.set(false)
        source?.cancel()
        source = null
    }

    private fun connect() {
        if (!started.get()) return
        source = factory.newEventSource(api.eventRequest(), listener)
    }

    private val listener = object : EventSourceListener() {
        override fun onOpen(eventSource: EventSource, response: Response) {
            Log.i(TAG, "SSE 已连接")
            attempt = 0
            reconnecting.set(false)
        }

        override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
            if (type == null || type == EVENT_UPDATE) {
                Log.d(TAG, "收到更新事件：$data")
                onUpdate()
            }
        }

        override fun onClosed(eventSource: EventSource) {
            Log.w(TAG, "SSE 被服务端关闭，准备重连")
            scheduleReconnect()
        }

        override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
            Log.w(TAG, "SSE 连接失败（HTTP ${response?.code}）", t)
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        source?.cancel()
        source = null
        if (!started.get()) return

        // 同时只会有一个重连任务在排队，onFailure/onClosed 双触发时不会起两条链
        if (!reconnecting.compareAndSet(false, true)) return

        val waitMs = backoff(++attempt)
        scope.launch {
            delay(waitMs)
            reconnecting.set(false)
            connect()
        }
    }

    private fun backoff(attempt: Int): Long {
        val exp = (1L shl (attempt - 1).coerceIn(0, 6)) * 1_000L // 1s, 2s, 4s ... 64s
        return exp.coerceAtMost(MAX_BACKOFF_MS) + Random.nextLong(0, 500)
    }

    private companion object {
        const val TAG = "SseClient"
        const val EVENT_UPDATE = "update"
        const val MAX_BACKOFF_MS = 60_000L
    }
}
