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
 * 一条「关于用户的长期记忆」。
 *
 * 为什么单独建表而不是塞进 DataStore：
 * 记忆会随对话持续增长，需要按类别/时间查询、单条开关、单条删除，
 * 用 JSON 一把梭的话每次改动都要整块重写，越用越慢。
 *
 * 为什么不存成 MessageEntity 的一种：
 * 记忆要跨会话复用、可被用户独立编辑，和消息的生命周期完全不同
 * （删掉会话不该抹掉从那次对话里学到的事实）。
 */
@Entity(tableName = "memories", indices = [Index("category"), Index("updatedAt")])
data class MemoryEntity(
    @PrimaryKey val id: String,
    /** 类别：profile(基本画像) | recent(近况) | people(重要的人) | preference(偏好) | other */
    val category: String,
    val content: String,
    /** 来源会话，便于追溯；手动添加为空 */
    val sourceConvId: String = "",
    /** 用户可关闭单条记忆 */
    val enabled: Boolean = true,
    /** 模型自动记录 vs 用户手写 */
    val auto: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long,
) {
    companion object {
        const val CAT_PROFILE = "profile"
        const val CAT_RECENT = "recent"
        const val CAT_PEOPLE = "people"
        const val CAT_PREFERENCE = "preference"
        const val CAT_OTHER = "other"

        /** 展示顺序，也是「超出 40 条时」的取舍顺序 */
        val CATEGORIES: List<Pair<String, String>> = listOf(
            CAT_PROFILE to "基本画像",
            CAT_RECENT to "近况",
            CAT_PEOPLE to "重要的人",
            CAT_PREFERENCE to "偏好",
            CAT_OTHER to "其他",
        )

        fun labelOf(category: String): String =
            CATEGORIES.firstOrNull { it.first == category }?.second ?: "其他"

        /** 模型可能编出别的类别名，统一兜到 other，避免出现空分组 */
        fun normalizeCategory(raw: String): String {
            val v = raw.trim().lowercase()
            return if (CATEGORIES.any { it.first == v }) v else CAT_OTHER
        }

        /**
         * 注入系统提示词时的取舍优先级：数值越小越优先。
         *
         * 近况最能提升「像记得我」的体感（她昨天说的加班今天被记住），
         * 其次是人物关系，偏好再次，基本画像几乎不变所以最不着急。
         */
        fun priority(category: String): Int = when (category) {
            CAT_RECENT -> 0
            CAT_PEOPLE -> 1
            CAT_PREFERENCE -> 2
            CAT_PROFILE -> 3
            else -> 4
        }
    }
}

@Dao
interface MemoryDao {

    /** 设置页用：全量，新→旧 */
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    /** 注入提示词用：只要用户没关掉的 */
    @Query("SELECT * FROM memories WHERE enabled = 1 ORDER BY updatedAt DESC")
    suspend fun enabledOnce(): List<MemoryEntity>

    /** 去重比对用：整表读一遍（记忆量级很小，几十到几百条） */
    @Query("SELECT * FROM memories")
    suspend fun allOnce(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun byId(id: String): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MemoryEntity)

    @Query("UPDATE memories SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE memories SET content = :content, updatedAt = :now WHERE id = :id")
    suspend fun updateContent(id: String, content: String, now: Long)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM memories")
    suspend fun clear()
}
