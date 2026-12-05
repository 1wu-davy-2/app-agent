package com.mindisle.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 一张生成出来的作品（静态图或 GIF）。
 *
 * 只存本地文件路径，不把 Base64 塞进数据库——
 * 4K 图 Base64 后接近 5MB，几十张就会把 Room 撑爆。
 */
@Entity(
    tableName = "image_works",
    indices = [Index("createdAt")]
)
data class ImageWorkEntity(
    @PrimaryKey val id: String,
    /** 用户当时填的提示词，用于「重新编辑生成」回填 */
    val prompt: String,
    /** image | gif */
    val kind: String,
    /** 本地文件绝对路径 */
    val filePath: String,
    /** 宽高，用于瀑布流占位 */
    val width: Int = 0,
    val height: Int = 0,
    /** 文件字节数 */
    val sizeBytes: Long = 0,
    /** 生成时用的 size，如 4096x2304；GIF 为 1024x1024 */
    val requestSize: String = "",
    /** GIF 帧数，静态图为 0 */
    val frameCount: Int = 0,
    /** GIF 每帧毫秒，静态图为 0 */
    val frameDurationMs: Int = 0,
    /** 是否文生图（false = 图生图） */
    val textToImage: Boolean = true,
    /**
     * 来源：`gen` = AI 生成，`user` = 用户在聊天里上传的图。
     *
     * 单独加这个字段而不是复用 [textToImage]，因为 textToImage=false
     * 同时包含「图生图生成的作品」和「用户上传」两种，语义会打架：
     * - 作品页只该显示 AI 生成的（source=gen）
     * - pruneOverflow 清理配额时不该删用户的图
     * - 备份的 att 事件要能标出 kind=user
     *
     * 必须声明 defaultValue：SQLite 的 `ALTER TABLE ADD COLUMN NOT NULL`
     * 强制要求带 DEFAULT，而 Room 校验 schema 时要求两边的建表语句**逐字一致**。
     * 不写 defaultValue 的话，迁移后 schema 不匹配，会触发
     * fallbackToDestructiveMigration 把整个库重建——用户数据全丢。
     */
    @androidx.room.ColumnInfo(defaultValue = "'gen'")
    val source: String = "gen",
    /**
     * 所属会话 id。空表示「生图页的独立作品」，不属于任何会话。
     *
     * 用来把图片归到会话文件夹下（`{标题}_{convId8}/images/`），
     * 用户打开 OSS 就能看到「这个会话的对话记录 + 它发过的图」在一起。
     */
    @androidx.room.ColumnInfo(defaultValue = "''")
    val convId: String = "",
    val createdAt: Long,
)

/**
 * 生成任务。任务与作品分开存：
 * 任务代表「正在跑」，作品代表「已产出」，任务结束后被删除。
 */
@Entity(tableName = "image_tasks")
data class ImageTaskEntity(
    @PrimaryKey val id: String,
    val prompt: String,
    /** image | gif */
    val kind: String,
    val requestSize: String = "",
    val frameCount: Int = 0,
    val frameDurationMs: Int = 0,
    val textToImage: Boolean = true,
    /** pending | running | done | failed */
    val status: String = "pending",
    /** 0–100，UI 进度条用 */
    val progress: Int = 0,
    val errorMessage: String = "",
    val createdAt: Long,
)

@Dao
interface ImageWorkDao {

    /** 作品页用：只显示 AI 生成的，排除用户在聊天里上传的图 */
    @Query("SELECT * FROM image_works WHERE source = 'gen' ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ImageWorkEntity>>

    /** 备份回填用：所有图都要传，包括用户上传的 */
    @Query("SELECT * FROM image_works ORDER BY createdAt DESC")
    suspend fun all(): List<ImageWorkEntity>

    @Query("SELECT * FROM image_works WHERE id = :id")
    suspend fun byId(id: String): ImageWorkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(work: ImageWorkEntity)

    @Query("DELETE FROM image_works WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM image_works")
    suspend fun count(): Int

    /**
     * 超出保留上限时，删掉最老的几条（只删记录，文件由仓库层清理）。
     *
     * 只统计 AI 生成的作品：用户上传的图不该占生成配额，
     * 更不该因为「生成了很多图」而被清掉。
     */
    @Query(
        "SELECT * FROM image_works WHERE source = 'gen' ORDER BY createdAt DESC LIMIT -1 OFFSET :keep"
    )
    suspend fun overflow(keep: Int): List<ImageWorkEntity>
}

@Dao
interface ImageTaskDao {

    @Query("SELECT * FROM image_tasks ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ImageTaskEntity>>

    @Query("SELECT * FROM image_tasks WHERE status IN ('pending','running') ORDER BY createdAt ASC")
    suspend fun active(): List<ImageTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: ImageTaskEntity)

    @Query("UPDATE image_tasks SET status = :status, progress = :progress, errorMessage = :error WHERE id = :id")
    suspend fun setStatus(id: String, status: String, progress: Int, error: String = "")

    @Query("DELETE FROM image_tasks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM image_tasks WHERE status IN ('done','failed')")
    suspend fun clearFinished()

    @Query("SELECT COUNT(*) FROM image_tasks WHERE status IN ('pending','running')")
    suspend fun activeCount(): Int
}
