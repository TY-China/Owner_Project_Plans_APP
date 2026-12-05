package cn.tychina.ownerplans.data.repository

import android.util.Log
import cn.tychina.ownerplans.data.local.ChangeItemEntity
import cn.tychina.ownerplans.data.local.ProjectDao
import cn.tychina.ownerplans.data.local.ProjectEntity
import cn.tychina.ownerplans.data.local.VersionEntity
import cn.tychina.ownerplans.data.model.ProjectWithVersions
import cn.tychina.ownerplans.data.model.VersionWithChanges
import cn.tychina.ownerplans.data.remote.ChangeItemDto
import cn.tychina.ownerplans.data.remote.ProjectDto
import cn.tychina.ownerplans.data.remote.SupabaseModule
import cn.tychina.ownerplans.data.remote.VersionDto
import cn.tychina.ownerplans.data.remote.toDomain
import cn.tychina.ownerplans.data.remote.toDomainOrNull
import cn.tychina.ownerplans.data.remote.toEntity
import cn.tychina.ownerplans.util.parseInstantOrNull
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.realtime.selectAsFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 数据层唯一入口。
 *
 * 数据流：
 *   Room（三张表） --combine--> StateFlow<List<ProjectWithVersions>>  -->  UI
 *   Supabase Realtime --写回--> Room                                --^
 *
 * 也就是说 UI 永远只消费本地库，远端只是「写入本地库的一只手」。
 * 好处：离线可用、冷启动立即有内容、Realtime 断线时也不会白屏。
 */
class ProjectRepository(
    private val dao: ProjectDao,
    private val client: SupabaseClient?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val realtimeStarted = AtomicBoolean(false)

    /** UI 的唯一订阅点 */
    val projects: StateFlow<List<ProjectWithVersions>> = combine(
        dao.observeProjects(),
        dao.observeVersions(),
        dao.observeChangeItems(),
    ) { projectRows, versionRows, changeRows ->
        assemble(projectRows, versionRows, changeRows)
    }
        .flowOn(io)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Application 启动时调用一次：先兜底拉一次快照，再挂上 Realtime */
    fun start() {
        refresh()
        startRealtime()
    }

    /**
     * 冷启动兜底 / 手动刷新。
     * Realtime 是主要同步手段，这里只解决「首次安装、进程被杀后重连」这两个场景。
     */
    fun refresh() {
        val client = client ?: run {
            Log.i(TAG, "Supabase 未配置，仅使用本地缓存")
            return
        }
        scope.launch {
            runCatching { pullSnapshot(client) }
                .onFailure { Log.w(TAG, "首次快照拉取失败，继续用缓存", it) }
        }
    }

    // ------------------------------------------------------------------
    // 远端 -> 本地
    // ------------------------------------------------------------------

    private suspend fun pullSnapshot(client: SupabaseClient) {
        val projects = client.from(SupabaseModule.TABLE_PROJECTS).select().decodeList<ProjectDto>()
        replaceProjects(projects)

        val versions = client.from(SupabaseModule.TABLE_VERSIONS).select().decodeList<VersionDto>()
        replaceVersions(versions)

        val changeItems = client.from(SupabaseModule.TABLE_CHANGE_ITEMS).select().decodeList<ChangeItemDto>()
        replaceChangeItems(changeItems)

        Log.d(TAG, "快照同步完成：${projects.size} 项目 / ${versions.size} 版本 / ${changeItems.size} 变更")
    }

    private fun startRealtime() {
        val client = client ?: return
        if (!realtimeStarted.compareAndSet(false, true)) return

        subscribeProjects(client)
        subscribeVersions(client)
        subscribeChangeItems(client)
    }

    private fun subscribeProjects(client: SupabaseClient) = scope.launch {
        retryWithBackoff("projects") {
            // NOTE: selectAsFlow 属于 realtime-kt（包名 io.github.jan.supabase.realtime），
            // 不在 postgrest 包里；且 3.x 必须显式传主键 KProperty1，2.x 的无参写法已移除。
            client.from(SupabaseModule.TABLE_PROJECTS)
                .selectAsFlow<ProjectDto>(ProjectDto::id)
                .collect { rows -> replaceProjects(rows) }
        }
    }

    private fun subscribeVersions(client: SupabaseClient) = scope.launch {
        retryWithBackoff("versions") {
            client.from(SupabaseModule.TABLE_VERSIONS)
                .selectAsFlow<VersionDto>(VersionDto::id)
                .collect { rows -> replaceVersions(rows) }
        }
    }

    private fun subscribeChangeItems(client: SupabaseClient) = scope.launch {
        retryWithBackoff("change_items") {
            client.from(SupabaseModule.TABLE_CHANGE_ITEMS)
                .selectAsFlow<ChangeItemDto>(ChangeItemDto::id)
                .collect { rows -> replaceChangeItems(rows) }
        }
    }

    /** Realtime 断线（切后台、弱网、服务端重启）时无限重连，指数退避封顶 60s */
    private suspend fun retryWithBackoff(channel: String, block: suspend () -> Unit) {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            try {
                block()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                attempt++
                val waitMs = (RETRY_BASE_MS * attempt).coerceAtMost(RETRY_MAX_MS)
                Log.w(TAG, "realtime[$channel] 中断，${waitMs}ms 后重连", e)
                delay(waitMs)
            }
        }
    }

    private suspend fun replaceProjects(rows: List<ProjectDto>) {
        val entities = rows.map { it.toEntity() }
        safeWrite("projects") {
            if (entities.isEmpty()) {
                dao.deleteAllProjects()
            } else {
                dao.upsertProjects(entities)
                dao.deleteProjectsNotIn(entities.map { it.id })
            }
        }
    }

    private suspend fun replaceVersions(rows: List<VersionDto>) {
        val entities = rows.map { it.toEntity() }
        safeWrite("versions") {
            if (entities.isEmpty()) {
                dao.deleteAllVersions()
            } else {
                dao.upsertVersions(entities)
                dao.deleteVersionsNotIn(entities.map { it.id })
            }
        }
    }

    private suspend fun replaceChangeItems(rows: List<ChangeItemDto>) {
        val entities = rows.map { it.toEntity() }
        safeWrite("change_items") {
            if (entities.isEmpty()) {
                dao.deleteAllChangeItems()
            } else {
                dao.upsertChangeItems(entities)
                dao.deleteChangeItemsNotIn(entities.map { it.id })
            }
        }
    }

    /**
     * versions 可能比 projects 先到，外键约束会直接抛异常。
     * 这类「时序问题」不应该让整条 Realtime 连接重建，所以吞掉并等下一次发射。
     */
    private suspend fun safeWrite(table: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "写入 $table 失败（多为外键时序问题），忽略本次", e)
        }
    }

    // ------------------------------------------------------------------
    // 组装
    // ------------------------------------------------------------------

    private fun assemble(
        projects: List<ProjectEntity>,
        versions: List<VersionEntity>,
        changeItems: List<ChangeItemEntity>,
    ): List<ProjectWithVersions> {
        val itemsByVersion = changeItems.groupBy { it.versionId }
        val versionsByProject = versions.groupBy { it.projectId }

        return projects.map { project ->
            val timeline = versionsByProject[project.id]
                .orEmpty()
                .sortedByDescending { it.releasedAtInstant() }
                .map { version ->
                    VersionWithChanges(
                        version = version.toDomain(),
                        changes = itemsByVersion[version.id]
                            .orEmpty()
                            .sortedBy { it.sortOrder }
                            .mapNotNull { it.toDomainOrNull() },
                    )
                }
            ProjectWithVersions(project = project.toDomain(), versions = timeline)
        }
    }

    private fun VersionEntity.releasedAtInstant(): Instant =
        parseInstantOrNull(releasedAt) ?: Instant.EPOCH

    private companion object {
        const val TAG = "ProjectRepository"
        const val RETRY_BASE_MS = 2_000L
        const val RETRY_MAX_MS = 60_000L
    }
}
