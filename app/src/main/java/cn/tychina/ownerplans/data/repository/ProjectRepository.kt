package cn.tychina.ownerplans.data.repository

import android.util.Log
import cn.tychina.ownerplans.data.local.ChangeItemEntity
import cn.tychina.ownerplans.data.local.ProjectDao
import cn.tychina.ownerplans.data.local.ProjectEntity
import cn.tychina.ownerplans.data.local.VersionEntity
import cn.tychina.ownerplans.data.model.ProjectWithVersions
import cn.tychina.ownerplans.data.model.VersionWithChanges
import cn.tychina.ownerplans.data.remote.ApiClient
import cn.tychina.ownerplans.data.remote.ProjectSnapshot
import cn.tychina.ownerplans.data.remote.SseClient
import cn.tychina.ownerplans.data.remote.toDomain
import cn.tychina.ownerplans.data.remote.toDomainOrNull
import cn.tychina.ownerplans.data.remote.toSnapshot
import cn.tychina.ownerplans.util.parseInstantOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.time.Instant

/**
 * 数据层唯一入口。
 *
 * 数据流：
 *   Room（三张表） --combine--> StateFlow<List<ProjectWithVersions>> --> UI
 *   GET /api/projects --写回--> Room                              --^
 *   SSE /api/events  --触发--> refresh()                           --^
 *
 * UI 永远只消费本地库：冷启动先渲染缓存，网络失败也不白屏；
 * 远端只是「写入本地库的一只手」，由后端 BFF 帮你把三张表拼好。
 */
class ProjectRepository(
    private val dao: ProjectDao,
    private val api: ApiClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private val scope = CoroutineScope(SupervisorJob() + io)

    /** 合并并发刷新：SSE 短时间连发多条事件时只跑一次网络请求 */
    private val refreshMutex = Mutex()

    private val sse = SseClient(
        api = api,
        scope = scope,
        onUpdate = { refresh() },
    )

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

    /** Application 启动时调用一次：先拉一次快照，再挂上 SSE 订阅 */
    fun start() {
        refresh()
        sse.start()
    }

    /** 进程退出前调用（Application 一般用不到，留给测试 / 显式停止） */
    fun stop() {
        sse.stop()
    }

    /**
     * 拉一次 `GET /api/projects` 覆盖本地缓存。
     * 触发时机：冷启动、SSE 收到 update、手动重试。
     */
    fun refresh() {
        scope.launch { refreshFromBackend() }
    }

    private suspend fun refreshFromBackend() {
        if (!refreshMutex.tryLock()) {
            Log.d(TAG, "已有刷新任务在跑，跳过本次")
            return
        }
        try {
            writeSnapshot(api.fetchProjects().toSnapshot())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "拉取 /api/projects 失败，继续用本地缓存", e)
        } finally {
            refreshMutex.unlock()
        }
    }

    // ------------------------------------------------------------------
    // 远端快照 -> 本地
    // ------------------------------------------------------------------

    /**
     * 三张表分开写，顺序必须是 projects -> versions -> change_items：
     * Room 里 versions.project_id / change_items.version_id 都有外键，
     * 先写子表会直接抛 SQLiteConstraintException。
     */
    private suspend fun writeSnapshot(snapshot: ProjectSnapshot) {
        safeWrite("projects") {
            if (snapshot.projects.isEmpty()) {
                dao.deleteAllProjects()
            } else {
                dao.upsertProjects(snapshot.projects)
                dao.deleteProjectsNotIn(snapshot.projects.map { it.id })
            }
        }

        safeWrite("versions") {
            if (snapshot.versions.isEmpty()) {
                dao.deleteAllVersions()
            } else {
                dao.upsertVersions(snapshot.versions)
                dao.deleteVersionsNotIn(snapshot.versions.map { it.id })
            }
        }

        safeWrite("change_items") {
            if (snapshot.changeItems.isEmpty()) {
                dao.deleteAllChangeItems()
            } else {
                dao.upsertChangeItems(snapshot.changeItems)
                dao.deleteChangeItemsNotIn(snapshot.changeItems.map { it.id })
            }
        }

        Log.d(
            TAG,
            "快照写入完成：${snapshot.projects.size} 项目 / ${snapshot.versions.size} 版本 / ${snapshot.changeItems.size} 变更",
        )
    }

    /** 单表写入失败不应该把整次刷新带崩，记一条日志等下一轮 */
    private suspend fun safeWrite(table: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "写入 $table 失败，忽略本次", e)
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
    }
}
