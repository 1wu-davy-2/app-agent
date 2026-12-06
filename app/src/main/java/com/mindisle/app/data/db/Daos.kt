package com.mindisle.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    /** 一次性取全部会话，历史回填用（按创建时间升序，老会话先传） */
    @Query("SELECT * FROM conversations ORDER BY createdAt ASC")
    suspend fun allOnce(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeById(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun byId(id: String): ConversationEntity?

    @Query(
        "SELECT * FROM conversations WHERE title LIKE '%' || :q || '%' " +
            "OR lastPreview LIKE '%' || :q || '%' ORDER BY pinned DESC, updatedAt DESC"
    )
    fun search(q: String): Flow<List<ConversationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ConversationEntity>)

    @Update
    suspend fun update(item: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM conversations")
    suspend fun clear()

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE conversations SET archived = :archived WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean)

    /** 某个会话派生出的分支数量，删除确认框里要提示「有 N 个分支」 */
    @Query("SELECT COUNT(*) FROM conversations WHERE parentConvId = :parentId")
    suspend fun countBranches(parentId: String): Int

    /** 取同父会话下已有的分支标题，用于给新分支算序号、避免重名 */
    @Query("SELECT title FROM conversations WHERE parentConvId = :parentId")
    suspend fun branchTitles(parentId: String): List<String>
}

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY createdAt ASC")
    fun observeByConversation(cid: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY createdAt ASC")
    suspend fun listByConversation(cid: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MessageEntity>)

    @Query("UPDATE messages SET content = :content, edited = 1 WHERE id = :id")
    suspend fun editContent(id: String, content: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :cid")
    suspend fun deleteByConversation(cid: String)

    @Query("DELETE FROM messages WHERE conversationId = :cid AND createdAt > :after")
    suspend fun deleteAfter(cid: String, after: Long)

    /** 按 imageWorkId 反查消息，用于清理残留的「正在画…」占位 */
    @Query("SELECT * FROM messages WHERE imageWorkId = :workId")
    suspend fun listByImageWorkId(workId: String): List<MessageEntity>

    /**
     * 统计除 [excludeConvId] 之外还有多少条消息引用这张图。
     *
     * 分叉会复制消息但共用同一个 imageWorkId，所以删会话时不能无脑删图文件——
     * 必须确认没有别的会话（含分支）还在引用它，否则会把分支里的图删成「图片已删除」。
     */
    @Query("SELECT COUNT(*) FROM messages WHERE imageWorkId = :workId AND conversationId != :excludeConvId")
    suspend fun countByImageWorkIdExcluding(workId: String, excludeConvId: String): Int
}

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        ImageWorkEntity::class,
        ImageTaskEntity::class,
        PendingBackupEntity::class,
        MemoryEntity::class,
    ],
    version = 11,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun imageWorkDao(): ImageWorkDao
    abstract fun imageTaskDao(): ImageTaskDao
    abstract fun pendingBackupDao(): PendingBackupDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        /** v1 → v2：messages 增加 sourceLabel（导入来源） */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN sourceLabel TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v2 → v3：messages 增加 durationMs（AI 回复耗时） */
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v3 → v4：messages 增加 imageThumbs（随消息发出的图片缩略图） */
        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN imageThumbs TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v4 → v5：新增生图作品表与任务表 */
        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `image_works` (
                        `id` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `width` INTEGER NOT NULL DEFAULT 0,
                        `height` INTEGER NOT NULL DEFAULT 0,
                        `sizeBytes` INTEGER NOT NULL DEFAULT 0,
                        `requestSize` TEXT NOT NULL DEFAULT '',
                        `frameCount` INTEGER NOT NULL DEFAULT 0,
                        `frameDurationMs` INTEGER NOT NULL DEFAULT 0,
                        `textToImage` INTEGER NOT NULL DEFAULT 1,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_image_works_createdAt` ON `image_works` (`createdAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `image_tasks` (
                        `id` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `requestSize` TEXT NOT NULL DEFAULT '',
                        `frameCount` INTEGER NOT NULL DEFAULT 0,
                        `frameDurationMs` INTEGER NOT NULL DEFAULT 0,
                        `textToImage` INTEGER NOT NULL DEFAULT 1,
                        `status` TEXT NOT NULL DEFAULT 'pending',
                        `progress` INTEGER NOT NULL DEFAULT 0,
                        `errorMessage` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        /** v5 → v6：messages 增加 imageWorkId（生图结果关联）与 turnId（同轮标识） */
        private val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN imageWorkId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN turnId TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v6 → v7：新增备份待传队列表 */
        private val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_backup` (
                        `id` TEXT NOT NULL,
                        `queue` TEXT NOT NULL,
                        `convId` TEXT NOT NULL,
                        `payload` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL DEFAULT 0,
                        `nextAttemptAt` INTEGER NOT NULL DEFAULT 0,
                        `lastError` TEXT NOT NULL DEFAULT '',
                        `status` TEXT NOT NULL DEFAULT 'pending',
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_backup_queue_createdAt` " +
                        "ON `pending_backup` (`queue`, `createdAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_backup_convId` " +
                        "ON `pending_backup` (`convId`)"
                )
            }
        }

        /**
         * v7 → v8：image_works 增加 source 字段。
         *
         * 用来区分「AI 生成」和「用户上传」——聊天里发的图现在也会落盘到
         * image_works（为了能备份到 OSS），但不能出现在作品页、
         * 也不能被 pruneOverflow 当配额清掉。
         *
         * 老数据全部标记为 gen（之前只有生成的作品）。
         */
        private val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `image_works` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'gen'"
                )
            }
        }

        /**
         * v8 → v9：image_works 增加 convId。
         *
         * 让聊天里的图能归到所属会话文件夹下，
         * OSS 上呈现为 `{标题}_{convId8}/images/xxx.jpg`。
         *
         * 老数据填 ''（无归属，按生图页的全局 images/ 处理）。
         * 同样必须带 DEFAULT，否则 ALTER TABLE 报错 / schema 校验不一致。
         */
        private val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `image_works` ADD COLUMN `convId` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v9 → v10：新增 memories 表（跨会话的长期记忆 / 用户画像）。
         *
         * 建表语句必须与 [MemoryEntity] 完全对应：字段顺序、类型、NOT NULL
         * 一个都不能差，否则 Room 启动校验失败，fallbackToDestructiveMigration
         * 会直接重建库——用户所有对话全丢。这个坑本项目踩过一次。
         *
         * 这里是新增表而不是 ALTER，所以不需要 DEFAULT；但字段顺序仍按
         * 实体声明顺序写，方便肉眼比对。
         */
        private val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memories` (
                        `id` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `sourceConvId` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `auto` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_category` ON `memories` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_updatedAt` ON `memories` (`updatedAt`)")
            }
        }

        /**
         * v10 → v11：conversations 增加 parentConvId / forkFromMsgId（对话分支）。
         *
         * ALTER TABLE ADD COLUMN 加 NOT NULL 列必须带 DEFAULT，否则 SQLite 直接报错；
         * 而 Room 启动时会拿实体生成的建表语句与库里实际结构逐字比对，
         * 两边 DEFAULT 不一致同样判定为 schema 不匹配，触发
         * fallbackToDestructiveMigration 重建库——用户所有对话全丢。
         * 所以实体上必须写 @ColumnInfo(defaultValue = "''")，与这里的 DEFAULT '' 严格对应。
         */
        private val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `conversations` ADD COLUMN `parentConvId` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `conversations` ADD COLUMN `forkFromMsgId` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        fun get(context: android.content.Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mindisle.db"
                )
                    // 提供 v1→…→v11 全链路，Room 会自动串联老库升级，不丢数据
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                        MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                        MIGRATION_10_11,
                    )
                    // 无可用迁移路径时才兜底重建
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
