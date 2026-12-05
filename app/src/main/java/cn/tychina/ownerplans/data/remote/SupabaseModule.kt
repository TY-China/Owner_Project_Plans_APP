package cn.tychina.ownerplans.data.remote

import cn.tychina.ownerplans.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime

/**
 * Supabase 单例。
 *
 * - 不装 auth-kt：访客直接匿名读，RLS 里 select 对 anon 开放。
 * - Ktor 引擎由 ktor-client-okhttp 提供（OkHttp 原生支持 WebSocket，Realtime 需要）。
 * - 未配置 URL / KEY 时返回 null，App 依然能启动（只展示 Room 缓存）。
 */
object SupabaseModule {

    const val TABLE_PROJECTS = "projects"
    const val TABLE_VERSIONS = "versions"
    const val TABLE_CHANGE_ITEMS = "change_items"

    val isConfigured: Boolean
        get() = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    val client: SupabaseClient? by lazy {
        if (!isConfigured) {
            null
        } else {
            createSupabaseClient(
                supabaseUrl = BuildConfig.SUPABASE_URL,
                supabaseKey = BuildConfig.SUPABASE_ANON_KEY,
            ) {
                install(Postgrest)
                install(Realtime) {
                    // 默认 20s 心跳，弱网下可适当放大
                    // heartbeatInterval = 30.seconds  // TODO: 确认 Realtime 配置项名称（不同版本有调整）
                }
            }
        }
    }
}
