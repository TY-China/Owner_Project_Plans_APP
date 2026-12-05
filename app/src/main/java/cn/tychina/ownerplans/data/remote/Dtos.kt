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
 * Supabase 行映射。字段名必须与 SQL 里的列名一致（snake_case），
 * 通过 @SerialName 映射到 Kotlin 属性。
 *
 * 所有字段都给默认值：即使远端多/少列（lazy migration）也不会直接解析失败。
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
) {
    fun toEntity(): ProjectEntity = ProjectEntity(
        id = id,
        name = name,
        description = description.orEmpty(),
        status = status ?: ProjectStatus.ACTIVE.raw,
        repoUrl = repoUrl,
        sortOrder = sortOrder,
        updatedAt = updatedAt,
    )
}

@Serializable
data class VersionDto(
    val id: String,
    @SerialName("project_id") val projectId: String,
    val version: String = "",
    @SerialName("released_at") val releasedAt: String = "",
    val notes: String? = null,
) {
    fun toEntity(): VersionEntity = VersionEntity(
        id = id,
        projectId = projectId,
        version = version,
        releasedAt = releasedAt,
        notes = notes,
    )
}

@Serializable
data class ChangeItemDto(
    val id: String,
    @SerialName("version_id") val versionId: String,
    val type: String = "",
    val content: String = "",
    @SerialName("sort_order") val sortOrder: Int = 0,
) {
    fun toEntity(): ChangeItemEntity = ChangeItemEntity(
        id = id,
        versionId = versionId,
        type = type,
        content = content,
        sortOrder = sortOrder,
    )
}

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
