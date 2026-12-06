package com.mindisle.app.data.repo

import android.content.Context
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.data.db.MemoryEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * 长期记忆（用户画像）仓库。
 *
 * 写入只有两个入口：模型调 `remember_fact` 工具、用户在设置页手动添加。
 * 刻意不做「后台自动抽取」——那需要额外 API 调用（用户自费，在意成本），
 * 且抽错了用户不知情。工具调用让用户全程可见、可关。
 */
class MemoryRepository(context: Context) {

    private val dao = AppDatabase.get(context).memoryDao()

    val all: Flow<List<MemoryEntity>> = dao.observeAll()

    suspend fun enabledOnce(): List<MemoryEntity> = dao.enabledOnce()

    /**
     * 模型或用户写入一条记忆。
     *
     * 去重规则：`content` 归一化后**精确**匹配（去空白、去标点、转小写），
     * 命中则只更新 `updatedAt`（顺带更新类别，因为模型可能这次分得更准），
     * 不新增。不做模糊匹配——把两条不同的事误合并，比留两条重复更糟。
     *
     * @return true 表示新增，false 表示命中已有记录只刷新了时间
     */
    suspend fun remember(
        category: String,
        content: String,
        sourceConvId: String = "",
        auto: Boolean = true,
    ): Boolean {
        val text = content.trim().take(120)
        if (text.isBlank()) return false
        val cat = MemoryEntity.normalizeCategory(category)
        val key = normalizeKey(text)

        val existing = dao.allOnce().firstOrNull { normalizeKey(it.content) == key }
        val now = System.currentTimeMillis()
        if (existing != null) {
            // 只刷新时间，内容与类别都保持原样：
            // 内容以第一次记下的为准（避免模型换个说法把原意改歪）；
            // 类别也不动（用户可能手动调整过分类，不该被自动覆盖）。
            dao.upsert(existing.copy(updatedAt = now))
            return false
        }
        dao.upsert(
            MemoryEntity(
                id = UUID.randomUUID().toString(),
                category = cat,
                content = text,
                sourceConvId = sourceConvId,
                enabled = true,
                auto = auto,
                createdAt = now,
                updatedAt = now,
            )
        )
        return true
    }

    /** 用户手动添加：标记 auto = false，设置页显示「手动」 */
    suspend fun addManual(category: String, content: String): Boolean =
        remember(category, content, sourceConvId = "", auto = false)

    suspend fun setEnabled(id: String, enabled: Boolean) = dao.setEnabled(id, enabled)

    suspend fun updateContent(id: String, content: String) {
        val text = content.trim().take(120)
        if (text.isBlank()) return
        dao.updateContent(id, text, System.currentTimeMillis())
    }

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun clearAll() = dao.clear()

    companion object {
        /**
         * 归一化：只保留字母数字与汉字，转小写。
         *
         * 用白名单而不是黑名单，是因为标点种类太多（全角、半角、emoji、各种引号），
         * 逐个列举永远漏。去掉一切非文字字符后，「他在准备考研。」和
         * 「他在准备考研」才会被判为同一条。
         */
        fun normalizeKey(raw: String): String = buildString {
            raw.forEach { c ->
                if (c.isLetterOrDigit()) append(c.lowercaseChar())
            }
        }
    }
}
