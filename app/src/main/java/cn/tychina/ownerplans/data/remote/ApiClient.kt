package cn.tychina.ownerplans.data.remote

import cn.tychina.ownerplans.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 客户端唯一的网络出口：Go 后端（BFF）。
 *
 * 这里没有 Supabase 地址、没有 anon key、没有任何密钥——客户端只认 [BuildConfig.API_BASE_URL]，
 * 上游凭据全部留在后端的环境变量里。
 */
class ApiClient(
    private val baseUrl: String = BuildConfig.API_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {

    /** GET /api/projects：后端返回已嵌套的项目树，直接映射成 DTO。 */
    suspend fun fetchProjects(): List<ProjectDto> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/projects")
            .header("Accept", "application/json")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ApiException(response.code, body.take(300))
            }
            if (body.isBlank()) return@use emptyList<ProjectDto>()
            json.decodeFromString<List<ProjectDto>>(body)
        }
    }

    /** 给 SseClient 用：SSE 请求需要 Accept: text/event-stream。 */
    fun eventRequest(): Request = Request.Builder()
        .url("$baseUrl/api/events")
        .header("Accept", "text/event-stream")
        .header("Cache-Control", "no-cache")
        .get()
        .build()

    fun okHttpClient(): OkHttpClient = httpClient

    companion object {
        /** 远端字段只会增不会减，ignoreUnknownKeys 让后端加字段时老版本 App 不崩 */
        val json: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/** 把 HTTP 状态码带出来，Repository 只记日志、不区分处理，排查时很有用。 */
class ApiException(val code: Int, val body: String) : IOException("HTTP $code $body")
