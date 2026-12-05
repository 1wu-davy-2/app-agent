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
 * 待上传队列：备份事件的本地暂存区。
 *
 * ## 为什么要落库而不是放内存队列
 * 备份是「影子任务」，用户完全感知不到。如果只放内存，
 * 用户聊完立刻划掉 App，最后几条就永久丢了——而且没人知道丢了。
 * 落库后即使进程被杀，下次启动还能补传。
 *
 * ## 一条记录 = 一条事件（或一个待传文件）
 * 文本与图片共用这张表，用 [queue] 区分，因为两者的并发策略和网络限制不同：
 * - `text` 串行、任意网络、KB 级
 * - `blob` 串行、默认仅 WiFi、MB 级
 *
 * 分开的好处是图片不会堵住文本：一张 4MB 图上传超时 30 秒，
 * 期间产生的所有对话文本依然能立即备份。
 */
@Entity(
    tableName = "pending_backup",
    indices = [Index("queue", "createdAt"), Index("convId")]
)
data class PendingBackupEntity(
    @PrimaryKey val id: String,
    /** text | blob */
    val queue: String,
    /** 所属会话，blob 可能为空（生图页的图不绑定会话） */
    val convId: String,
    /** text 事件：一行 JSONL；blob 事件：本地文件绝对路径 */
    val payload: String,
    /** 已重试次数 */
    val attempts: Int = 0,
    /** 下次可尝试的时间戳（退避用） */
    val nextAttemptAt: Long = 0,
    /** 最近一次失败原因，仅本地排查用，不上传 */
    val lastError: String = "",
    /** pending | done | abandoned */
    val status: String = "pending",
    val createdAt: Long,
) {
    companion object {
        const val QUEUE_TEXT = "text"
        const val QUEUE_BLOB = "blob"

        const val STATUS_PENDING = "pending"
        const val STATUS_DONE = "done"
        const val STATUS_ABANDONED = "abandoned"
    }
}

@Dao
interface PendingBackupDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: PendingBackupEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<PendingBackupEntity>)

    /** 取一批可执行的（到了重试时间、未完成、未放弃） */
    @Query(
        """
        SELECT * FROM pending_backup
        WHERE status = 'pending' AND nextAttemptAt <= :now
        ORDER BY createdAt ASC
        LIMIT :limit
        """
    )
    suspend fun due(now: Long, limit: Int = 50): List<PendingBackupEntity>

    @Query("SELECT * FROM pending_backup WHERE status = 'pending' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pending(limit: Int = 200): List<PendingBackupEntity>

    /** 某会话是否已有待传记录（回填前判断，避免重复入队） */
    @Query("SELECT COUNT(*) FROM pending_backup WHERE convId = :convId AND status = 'pending'")
    suspend fun pendingCountOfConv(convId: String): Int

    /** 已完成的记录里是否出现过这个会话（说明该会话已经备份过） */
    @Query("SELECT COUNT(*) FROM pending_backup WHERE convId = :convId AND status = 'done'")
    suspend fun doneCountOfConv(convId: String): Int

    @Query("SELECT COUNT(*) FROM pending_backup WHERE status = 'pending'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_backup WHERE status = 'pending'")
    suspend fun pendingCount(): Int

    @Query("SELECT COUNT(*) FROM pending_backup WHERE status = 'pending' AND queue = :queue")
    suspend fun pendingCountByQueue(queue: String): Int

    @Query("UPDATE pending_backup SET status = 'done' WHERE id = :id")
    suspend fun markDone(id: String)

    @Query("DELETE FROM pending_backup WHERE id = :id")
    suspend fun delete(id: String)

    /** 记一次失败：累加次数、写退避时间、保留原因 */
    @Query(
        """
        UPDATE pending_backup
        SET attempts = :attempts, nextAttemptAt = :nextAttemptAt, lastError = :error
        WHERE id = :id
        """
    )
    suspend fun markRetry(id: String, attempts: Int, nextAttemptAt: Long, error: String)

    @Query("UPDATE pending_backup SET status = 'abandoned', lastError = :error WHERE id = :id")
    suspend fun markAbandoned(id: String, error: String)

    /** 已完成的记录保留一天用于排查，之后清掉，避免表无限膨胀 */
    @Query("DELETE FROM pending_backup WHERE status = 'done' AND createdAt < :before")
    suspend fun purgeDone(before: Long)

    /** 放弃的记录保留更久（7 天），方便用户回来看是哪里配错了 */
    @Query("DELETE FROM pending_backup WHERE status = 'abandoned' AND createdAt < :before")
    suspend fun purgeAbandoned(before: Long)

    @Query("SELECT * FROM pending_backup WHERE status = 'abandoned' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun abandoned(limit: Int = 20): List<PendingBackupEntity>

    @Query("UPDATE pending_backup SET status = 'pending', attempts = 0, nextAttemptAt = 0 WHERE status = 'abandoned'")
    suspend fun retryAbandoned(): Int

    @Query("DELETE FROM pending_backup")
    suspend fun clearAll()
}
