package cn.tychina.ownerplans.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {

    // ---------------- 读取（驱动 UI） ----------------

    @Query("SELECT * FROM projects ORDER BY sort_order ASC, name ASC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM versions ORDER BY released_at DESC")
    fun observeVersions(): Flow<List<VersionEntity>>

    @Query("SELECT * FROM change_items ORDER BY sort_order ASC")
    fun observeChangeItems(): Flow<List<ChangeItemEntity>>

    // ---------------- 写入（Realtime / 冷启动拉取） ----------------

    @Upsert
    suspend fun upsertProjects(items: List<ProjectEntity>)

    @Upsert
    suspend fun upsertVersions(items: List<VersionEntity>)

    @Upsert
    suspend fun upsertChangeItems(items: List<ChangeItemEntity>)

    /**
     * 用远端快照覆盖本地。远端删除的行在本地也要删掉，
     * 否则卡片会一直停留在缓存里的旧版本。
     * 调用方必须保证 ids 非空（空集合的 NOT IN () 在 SQLite 里不可靠）。
     */
    @Query("DELETE FROM projects WHERE id NOT IN (:ids)")
    suspend fun deleteProjectsNotIn(ids: List<String>)

    @Query("DELETE FROM versions WHERE id NOT IN (:ids)")
    suspend fun deleteVersionsNotIn(ids: List<String>)

    @Query("DELETE FROM change_items WHERE id NOT IN (:ids)")
    suspend fun deleteChangeItemsNotIn(ids: List<String>)

    @Query("DELETE FROM projects")
    suspend fun deleteAllProjects()

    @Query("DELETE FROM versions")
    suspend fun deleteAllVersions()

    @Query("DELETE FROM change_items")
    suspend fun deleteAllChangeItems()

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun countProjects(): Int
}
