package cn.tychina.ownerplans.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 本地缓存表结构。表名 / 列名与 Supabase 完全一致，
 * 方便 DTO 与 Entity 之间一对一直转，排查问题时也少一层心智负担。
 */

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val status: String,
    @ColumnInfo(name = "repo_url") val repoUrl: String?,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: String?,
)

@Entity(
    tableName = "versions",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["project_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("project_id")],
)
data class VersionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    val version: String,
    @ColumnInfo(name = "released_at") val releasedAt: String,
    val notes: String?,
)

@Entity(
    tableName = "change_items",
    foreignKeys = [
        ForeignKey(
            entity = VersionEntity::class,
            parentColumns = ["id"],
            childColumns = ["version_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("version_id")],
)
data class ChangeItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "version_id") val versionId: String,
    val type: String,
    val content: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)
