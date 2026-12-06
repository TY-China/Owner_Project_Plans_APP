package cn.tychina.ownerplans.data.remote

import cn.tychina.ownerplans.data.local.ChangeItemEntity
import cn.tychina.ownerplans.data.local.ProjectEntity
import cn.tychina.ownerplans.data.local.VersionEntity
import cn.tychina.ownerplans.data.model.ChangeItem
import cn.tychina.ownerplans.data.model.ChangeType
import cn.tychina.ownerplans.data.model.Project
import cn.tychina.ownerplans.data.model.ProjectStatus
import cn.tychina.ownerplans.data.model.Version
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Go 后端 `GET /api/projects` 的响应模型。
 *
 * 后端已经按「项目 -> 版本 -> 变更/Release」嵌套组装好，客户端拿到的就是可以直接入库的扁平数据，
 * 不需要像直连 PostgREST 那样自己拼三张表。
 *
 * 字段名与后端 / Supabase 列名一致（snake_case），用 @SerialName 映射；
 * 所有字段带默认值，远端多/少列也不会解析失败（Json 已开 ignoreUnknownKeys）。
 */

@Serializable
data class ProjectDto(
    val id: String,
    val name: String = "",
    val description: String? = null,
    val status: String? = null,
    @SerialName("repo_url") val repoUrl: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    val versions: List<VersionDto> = emptyList(),
)

@Serializable
data class VersionDto(
    val id: String,
    @SerialName("project_id") val projectId: String,
    val version: String = "",
    @SerialName("released_at") val releasedAt: String = "",
    val notes: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    val changes: List<ChangeItemDto> = emptyList(),
    // 客户端目前不在 UI 上展示 Release（卡片底部按钮走固定 releases 页面），
    // 但仍然解析并入库，方便后续做「按版本下载」。
    val releases: List<ReleaseDto> = emptyList(),
)

@Serializable
data class ChangeItemDto(
    val id: String,
    @SerialName("version_id") val versionId: String,
    val type: String = "",
    val content: String = "",
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class ReleaseDto(
    val id: String,
    @SerialName("version_id") val versionId: String,
    val platform: String = "",
    val url: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    val notes: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
)

/** 一次快照的扁平结果：三张表各自的实体列表，正好对应 Room 的三次 upsert。 */
data class ProjectSnapshot(
    val projects: List<ProjectEntity>,
    val versions: List<VersionEntity>,
    val changeItems: List<ChangeItemEntity>,
)

fun List<ProjectDto>.toSnapshot(): ProjectSnapshot {
    val projects = ArrayList<ProjectEntity>(size)
    val versions = ArrayList<VersionEntity>()
    val changes = ArrayList<ChangeItemEntity>()

    for (project in this) {
        projects += project.toEntity()
        for (version in project.versions) {
            versions += version.toEntity()
            version.changes.mapTo(changes) { it.toEntity() }
        }
    }
    return ProjectSnapshot(projects = projects, versions = versions, changeItems = changes)
}

fun ProjectDto.toEntity(): ProjectEntity = ProjectEntity(
    id = id,
    name = name,
    description = description.orEmpty(),
    status = status ?: ProjectStatus.ACTIVE.raw,
    repoUrl = repoUrl,
    sortOrder = sortOrder,
    updatedAt = updatedAt,
)

fun VersionDto.toEntity(): VersionEntity = VersionEntity(
    id = id,
    projectId = projectId,
    version = version,
    releasedAt = releasedAt,
    notes = notes,
)

fun ChangeItemDto.toEntity(): ChangeItemEntity = ChangeItemEntity(
    id = id,
    versionId = versionId,
    type = type,
    content = content,
    sortOrder = sortOrder,
)

// ---------------- Entity -> Domain ----------------

fun ProjectEntity.toDomain(): Project = Project(
    id = id,
    name = name,
    description = description,
    status = ProjectStatus.fromRaw(status),
    repoUrl = repoUrl,
    sortOrder = sortOrder,
    updatedAt = updatedAt,
)

fun VersionEntity.toDomain(): Version = Version(
    id = id,
    projectId = projectId,
    version = version,
    releasedAt = releasedAt,
    notes = notes,
)

/** 未知 type（比如后台手工插入了脏数据）直接丢弃，不让 UI 崩 */
fun ChangeItemEntity.toDomainOrNull(): ChangeItem? {
    val parsed = ChangeType.fromRaw(type) ?: return null
    return ChangeItem(
        id = id,
        versionId = versionId,
        type = parsed,
        content = content,
    )
}
