package cn.tychina.ownerplans.data.model

import java.time.Instant
import java.time.OffsetDateTime

/**
 * 项目状态。数据库里存的是英文枚举值（projects.status），
 * 展示文案在这里统一维护，避免 UI 层散落字符串。
 */
enum class ProjectStatus(val raw: String, val label: String) {
    ACTIVE("active", "活跃"),
    MAINTAINING("maintaining", "维护中"),
    ARCHIVED("archived", "归档"),
    ;

    companion object {
        fun fromRaw(raw: String?): ProjectStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

/**
 * 变更条目类型。数据库 change_items.type 只允许这四种取值。
 */
enum class ChangeType(val raw: String, val label: String) {
    ADDED("added", "Added"),
    CHANGED("changed", "Changed"),
    FIXED("fixed", "Fixed"),
    REMOVED("removed", "Removed"),
    ;

    companion object {
        fun fromRaw(raw: String?): ChangeType? =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) }
    }
}

data class Project(
    val id: String,
    val name: String,
    val description: String,
    val status: ProjectStatus,
    val repoUrl: String?,
    val sortOrder: Int,
    val updatedAt: String?,
)

data class Version(
    val id: String,
    val projectId: String,
    val version: String,
    val releasedAt: String,
    val notes: String?,
) {
    /** released_at 可能是带时区的字符串，排序时统一换算成 Instant；解析失败退化到 0，保证不崩 */
    val releasedAtInstant: Instant
        get() = runCatching { OffsetDateTime.parse(releasedAt).toInstant() }
            .recoverCatching { Instant.parse(releasedAt) }
            .getOrDefault(Instant.EPOCH)
}

data class ChangeItem(
    val id: String,
    val versionId: String,
    val type: ChangeType,
    val content: String,
)

/** 一个版本 + 它下面按 Added / Changed / Fixed / Removed 归好类的变更条目 */
data class VersionWithChanges(
    val version: Version,
    val changes: List<ChangeItem>,
) {
    /** 固定分组顺序，空分组不返回 */
    val groupedChanges: List<Pair<ChangeType, List<ChangeItem>>>
        get() = ChangeType.entries.mapNotNull { type ->
            changes.filter { it.type == type }
                .takeIf { it.isNotEmpty() }
                ?.let { type to it }
        }
}

/** 一张卡片要展示的全部数据 */
data class ProjectWithVersions(
    val project: Project,
    val versions: List<VersionWithChanges>,
) {
    val latestVersion: Version? get() = versions.firstOrNull()?.version

    /** 卡片收起时只露出前三个版本号 */
    val versionLabels: List<String> get() = versions.map { it.version.version }
}
