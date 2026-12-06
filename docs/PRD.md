# 心屿 MindIsle · PRD 与实现说明

> 这是接手这个工程**第一份该读的文档**。
>
> 它同时承担两个职责：说清「产品是什么」（PRD 部分），以及说清「代码为什么长这样」（实现说明部分）。
> 后者更重要——这个工程里有大量「看起来可以简化、但一简化就出事」的地方，理由都记在下面。
>
> - 最后更新：2026-12-06 · v1.3.0 / versionCode 19
> - 主题方案文档（不重复本文内容）：`docs/主动关怀与每日提醒方案.md`、`docs/TTS-语音朗读方案.md`、`docs/语音朗读实现说明.md`

---

## 一、工程概况

| 项 | 值 |
|---|---|
| 应用 | 心屿 MindIsle，个人自用的 Android AI 陪伴 App |
| 定位 | 单机、单用户、无后端。数据全部本地（Room + DataStore） |
| 版本 | 1.3.0 / versionCode 19 / build 48（构建号 = `git rev-list --count HEAD`） |
| 语言 | Kotlin 2.0.21 + Jetpack Compose（BOM 2024.10.01）+ Material3 |
| 关键依赖 | Room 2.6.1 / DataStore 1.1.1 / OkHttp 4.12（含 SSE）/ kotlinx.serialization 1.7.3 |
| 构建 | AGP 8.5.2 / Gradle 8.9 / JDK 17 / minSdk 26 / targetSdk 35 |
| 规模 | 79 个 Kotlin 文件、约 2.5 万行 |
| 分发 | GitHub Actions 出 debug APK，`github.com/1wu-davy-2/app-agent`，不上架应用商店 |
| 目标机型 | 小米 HyperOS、vivo OriginOS（这两家的后台管控是很多功能的真实约束） |

### 1.1 目录地图

```
app/src/main/java/com/mindisle/app/
├── MainActivity.kt        单 Activity；边到边、系统栏图标同步、ON_RESUME 钩子
├── MindIsleApp.kt         Application；崩溃日志安装、通知渠道、提醒自愈
├── reminder/              每日提醒（7 文件，见 §4.7）
├── audio/                 Edge TTS 语音朗读（6 文件）
├── data/
│   ├── db/                Room 实体 + DAO + 迁移链（v1→v11）
│   ├── remote/            三协议客户端、工具声明、生图/额度 API、模型探测
│   ├── repo/              ChatRepository / ImageRepository / MemoryRepository
│   ├── backup/            阿里云 OSS 备份（手写 V4 签名）
│   ├── model/             Models.kt：所有 @Serializable 配置模型
│   ├── prefs/             StoreRepo：整份 StoreRoot JSON 存 DataStore
│   ├── secure/            SecretBox（AES-GCM）、BuiltInSecrets
│   ├── health/            模型可用性检测
│   └── update/            检查更新（GitHub Releases）
├── ui/
│   ├── RootScreen.kt      手写导航栈（sealed Screen + mutableStateListOf）
│   ├── screens/           18 个页面
│   ├── components/        通用组件（MarkdownText、SurfaceCard、SettingRow…）
│   └── theme/             双主题 + 5 套强调色
├── util/                  导入解析、崩溃日志、图片压缩、token 估算…
└── vm/                    AppViewModel（全局）+ ChatViewModel（单会话）
```

### 1.2 导航结构

没有用 navigation-compose。`RootScreen` 里维护 `mutableStateListOf<Screen>` 当栈，`BackHandler` 逐层 pop。

- **5 个底栏 Tab**：对话 / 角色 / **生成** / 技能 / 设置（生成居中）
- **详情页**：Chat、Providers、ProviderEdit、RoleEdit、SkillEdit、Import、Memory、**Reminder**、ImageCreate、ImageView

`tabIndex` 必须放在 `RootScreen` 而不是 `TabsScreen`——否则从任意 Tab 进详情页再返回，Tab 会被重置回「对话」。

---

## 二、数据模型

### 2.1 Room（当前 v11）

| 表 | 职责 | 关键字段 |
|---|---|---|
| `conversations` | 会话 | `skillIdsCsv`、`pinned`、`archived`、**`parentConvId`**、**`forkFromMsgId`** |
| `messages` | 消息 | `reasoning`、`imageThumbs`、`imageWorkId`、`turnId` |
| `image_works` | 生图作品 / 用户上传图 | `source` = gen 或 user、`convId`、`filePath` |
| `image_tasks` | 生图任务队列 | `status`、`progress` |
| `pending_backup` | 备份待传队列 | `queue` = text 或 blob、`attempts`、`nextAttemptAt` |
| **`memories`** | 长期记忆 / 用户画像 | `category`、`content`、`enabled`、`auto` |

迁移链 `MIGRATION_1_2` → `MIGRATION_10_11` 全部手写，`fallbackToDestructiveMigration()` 只是最后兜底。

> ### ⚠️ 红线 1：改表结构必须逐字对齐
>
> `ALTER TABLE ADD COLUMN NOT NULL` 在 SQLite 里**强制要求 DEFAULT**，而 Room 校验 schema 时是**逐字比对建表语句**。
>
> 少写一个 `@ColumnInfo(defaultValue = "''")` → schema 不匹配 → 触发 `fallbackToDestructiveMigration` → **整个数据库重建，用户所有对话消失**。
>
> 本项目踩过（v7→v8 加 `image_works.source` 时）。规范做法：
> 1. Entity 上写 `@ColumnInfo(defaultValue = "...")`
> 2. 迁移 SQL 里写 `DEFAULT ...`
> 3. **用 Python sqlite3 建旧库 + 灌真实数据 + 跑迁移 SQL + 断言行数和内容**，不能只看代码「觉得对」
> 4. 与 `app/build/generated/ksp/.../AppDatabase_Impl.java` 里的 DDL 逐字比对

### 2.2 DataStore（`StoreRoot`）

整份配置作为一个 JSON blob 存在 `mindisle_store` 里：providers / roles / skills / settings。

**加字段的代价**：`AppSettings` 是 `@Serializable` + `encodeDefaults = true`，**所有新字段必须有默认值**——老版本 JSON 里没有这个 key，靠默认值补齐，这样加字段不需要迁移。反过来说，**不要给新字段设计「无默认值」的语义**。

**写入的代价**：每次 `saveSettings` 都会把整份 JSON（含所有 provider/role/skill）读出来再序列化回去。所以：
- 高频状态不要放进来（如 `lastForegroundAt` 走 SharedPreferences，见 `reminder/ReminderRuntime.kt`）
- 一次业务里多处改状态要**合并成一次落盘**（`ReminderReceiver` 用 `dirty` 标记收口）

---

## 三、功能域总览

| 功能 | 状态 | 主要文件 |
|---|---|---|
| 三协议对话（OpenAI / Responses / Anthropic） | 已完成 | `data/remote/ChatApi.kt`、`ChatRepository.kt` |
| 多服务商多模型 + 逐模型参数 | 已完成 | `data/model/Models.kt`、`ProviderEditScreen.kt` |
| 角色系统（6 内置） | 已完成 | `data/Seeds.kt` |
| 技能系统（25 内置）+ 导入 | 已完成 | `data/Seeds.kt`、`SkillsScreen.kt` |
| **技能冲突检测** | 2026-12-06 新增 | `Seeds.skillConflictPairs`、`ui/components/Common.kt` |
| 生图（文生图/图生图/GIF）+ AI 工具调用 | 已完成 | `data/repo/ImageRepository.kt`、`ChatTools.kt` |
| 语音朗读（Edge TTS） | 已完成 | `audio/`（6 文件） |
| **记忆系统 / 用户画像** | 2026-12-06 新增 | `MemoryRepository.kt`、`MemoryScreen.kt` |
| **对话分支** | 2026-12-06 新增 | `ChatRepository.forkConversation` |
| **每日提醒** | 2026-12-06 新增 | `reminder/`（7 文件） |
| OSS 备份（只写不读） | 已完成 | `data/backup/`（6 文件） |
| 检查更新 + 新人引导 + 打赏提醒 | 已完成 | `data/update/`、`OnboardingScreen.kt` |

---

## 四、本次新增功能（2026-12-06）

这一批是同一轮迭代做的四件事，彼此有依赖关系，按依赖顺序说明。

### 4.1 技能冲突检测

**问题**：技能不是「功能开关」，而是一段**直接拼进 system prompt 的行为指令**。挂上两条指令矛盾的技能时，模型会两边都只做一半，用户看到的是答非所问，但界面上完全没有任何提示。

**实现**：
- `Skill.conflictsWith: List<String>` 字段
- 冲突关系由 `Seeds.skillConflictPairs` 这张**单表**定义，`conflictsOf(id)` 从表反推
  - 这样结构上杜绝「A 写了 B、B 忘了写 A」——不需要手写双向
- `conflictsIn(selected, all)` 用排序后的 `a|b` key 去重，输出按声明顺序稳定（避免每次渲染文案顺序闪）
- UI 是**纯展示层**：勾上冲突技能**不拦截**（用户可能就是想自己权衡），只在技能区下方出提示条，点击弹「保留 X 取消 Y / 保留 Y 取消 X / 都留着」

**5 对冲突**（只收「同一轮指令直接打架」，不收「方向相近只是稀释」）：

| 冲突对 | 为什么打架 |
|---|---|
| 深度倾听 ↔ 落地行动 | 前者禁止对方没说完就给方案，后者要求立刻给第一步动作 |
| 情绪急救 ↔ 认知重构 | 前者要停掉所有分析追问只稳住身体，后者核心就是拆解和追问 |
| 闲聊接话 ↔ 苏格拉底提问 | 前者禁止追问，后者全靠追问 |
| 暧昧大师 ↔ 示好不卑微 | 前者留白试探压频率，后者直接给直球话术 |
| 心动升温 ↔ 关系降温 | 前者要求主动推进，后者要求停手等对方 |

**刻意没收**：暧昧大师 ↔ 心动升温（都是推进，属稀释不属抵消）、心动升温 ↔ 表白时机（逻辑一致）、边界感提醒 ↔ 拒绝不内疚（互补）。**误报比漏报更伤**。

> ### ⚠️ 红线 2：`ensureSkills` 必须同步新字段
>
> `StoreRepo.ensureSkills(seed)` 负责把新增的内置技能补进已存数据，并同步内置技能的 `prompt/description/triggers/category`。
>
> 给 `Skill` 加字段时**必须在这里加上同步**，否则老用户数据里该字段恒为默认值（空列表），新功能对老用户完全失效，且**编译期无任何提示**。

### 4.2 技能挂载上限与默认预选

- `Seeds.MAX_SKILLS_PER_CONVERSATION = 5`
  - 为什么 5 不是 8：技能是拼进 system prompt 的行为指令，彼此会覆盖。实测 5 条内基本不打架，超 8 条明显互相稀释。取 5 是因为 25 选 5 是一次有意识的取舍，允许选 8 会让人倾向于「差不多都勾上」，等于放弃筛选。
- `Seeds.roleDefaultSkills` + `defaultSkillsFor(roleId, available)`：按角色给推荐组合
  - 心屿 3 个 / 情绪梳理师 5 个 / 关系参谋 3 个 / 编程·写作·空白 0 个
  - **危机识别（安全）刻意放进陪伴类和梳理类角色的默认组**——这是唯一的安全相关技能，不该让用户自己去 25 条里找
  - 不写进 `Role` 数据类：老用户的角色已落盘，加字段补不到他们身上
- 首页创建面板：切角色时自动铺推荐，但用户一旦手动勾过就不再覆盖（`skillsTouched` 标记），否则切个角色就清空挑选结果
- 老会话给「套用『角色名』推荐技能」入口——不自动改用户数据，点一下才写

> ### ⚠️ 红线 3：长列表面板必须能滚动
>
> 内置技能 25 个，纵向铺开远超一屏。`ConversationSettingsSheet` 曾设了 `heightIn(max = 620.dp)` 但**漏了 `verticalScroll`**，超出部分被直接裁掉且滚不动——用户只能看到前 5~6 条技能，底部的「管理模型与技能」按钮完全点不到。
>
> 症状很像「数据丢了」，实际是 UI 裁切。**凡是可能超过一屏的面板，`heightIn` 和 `verticalScroll` 要成对出现。**

### 4.3 记忆系统 / 用户画像

**目标**：让 AI 跨会话记住用户的近况、偏好、重要的人。

**为什么不做「后台自动抽取」**：那需要每轮额外一次 API 调用（用户自费且对成本敏感——生图 0.08 USD/张他都在意），而且抽错了用户不知情，错误事实会长期污染画像。

**两个入口**：
1. **工具调用 `remember_fact`**：模型自己判断「这条值得长期记住」时写入
2. **手动添加**：设置页可加、可改、可关单条、可删

**数据**：`memories` 表（DB v9→v10），5 个类别 `profile / recent / people / preference / other`。

**去重**：`content` 归一化后**精确**匹配（去空白标点、转小写），命中只刷 `updatedAt`，不新增、不覆盖内容与类别。**不做模糊匹配**——把两件事误合并比留两条重复更糟。

**注入**：`buildSystemPrompt` 顺序是 `角色 → 记忆 → 技能 → 时间`
- 最多 40 条（≈1.2k token），总字数 2000 封顶
- 超 40 条时按类别优先级取舍：近况 > 重要的人 > 偏好 > 基本画像 > 其他（近况最能让用户产生「她真的记得我」的感觉）
- 空记忆整段不出现，不留空标题（否则模型会自己编一段画像）

**工具调用的关键区别**——生图 vs 记忆：

| | 生图 | 记忆 |
|---|---|---|
| 占位气泡 | 插「正在画…」 | 无 |
| 落库 | 追加图片消息 | 无 |
| **第二轮请求** | 有（回填 tool_result 让模型说话） | **无** |
| 失败提示 | 有 | 静默 |

记忆不产生需要模型回应的结果，触发第二轮等于每记一条多花一次 API 费用。`followReq` 里也补了 `enableMemoryTool = false` 防重复触发。

**额外修的一个坑**：模型可能**只调工具不说话**（纯陈述句很常见），此时 content 为空，照原逻辑会落一条空气泡。现在直接丢弃占位并从 `_messages` 移除——**必须手动移除**，否则 DB Flow 无变化、占位会永久留在列表里。

> ### ⚠️ 红线 4：记忆场景要从 `THINKING_AUTO` 起步，并保留兜底
>
> 记忆默认开启。若沿用 `FULL` 档会发 `thinking: disabled`，等于把所有人的 DeepSeek 思考模式悄悄关掉——回复质量实打实下降且用户无感知。
>
> 所以 `buildRequest` 里：**只声明记忆工具、不声明生图工具、且协议默认档是 `FULL` 时，从 `THINKING_AUTO` 起步**。生图场景不动。
>
> 但这条链（`THINKING_AUTO → THINKING_NO_STREAM → FLAT_PLAIN → FLAT_TYPED → ANTHROPIC_FLAT`）**没有任何一档会关思考**。而 DeepSeek V4 有一类网关恰恰「带 tools + 开思考」就 400，此时链走完也修不好，会落到「放弃工具」，记忆功能整个失效。
>
> 因此 `Format.fallback(start)` 兜底回 `FULL`。两个必须处理的点：
> 1. **起点是 `FULL` 时不兜底**，否则等于把整条链重跑一遍（多 6 次无用请求）
> 2. **`usedFallback` 之后一律终止**，否则 `FULL.next()` 回到 `THINKING_AUTO` 会无限循环

### 4.4 对话分支

**目标**：「重新生成」会覆盖原回复，用户没法保留两个版本的走向。现在可以从会话任意位置分叉，保留分叉点之前的全部历史，之后两条线独立发展。

**数据**：`ConversationEntity` 加 `parentConvId`（分叉来源）+ `forkFromMsgId`（分叉点），DB v10→v11。

**两个入口**：
- 聊天页标题菜单 →「复制为新会话」（整段复制）
- 长按任意消息 →「从这条分叉」（保留到这条为止）

**确认框里的条数按实际会复制的条数算**（已排除占位和空失败消息），不能说「10 条」结果进去只有 8 条。

> ### ⚠️ 红线 5：复制消息必须重新生成 id，否则父会话被清空
>
> `MessageDao.upsert` 是 `OnConflictStrategy.REPLACE`。复制消息时若沿用旧 message id，SQLite 的 REPLACE 会**先删后插**——而新旧记录主键相同，删掉的正是父会话那条。
>
> 实测（Python sqlite3）：
> ```
> 错误做法：父会话 0 条，分支 3 条   ← 父会话被清空
> 正确做法：父会话 3 条，分支 3 条   ← 互不影响
> ```
>
> 所以复制时每条消息都 `UUID.randomUUID()` 重新生成 id。**不可省略**。

> ### ⚠️ 红线 6：删会话时不能无差别删图片文件
>
> 分叉只共享 `imageWorkId`、不复制图片文件（可能几十 MB）。但 `deleteWorksOfConversation` 原本是「按本会话的 imageWorkId 直接删文件」，删父会话会把分支还在引用的图一起删掉，分支里变成一片灰块。
>
> 修法：删之前先查 `countByImageWorkIdExcluding(wid, convId)`，还有别的会话在用就只解除本会话引用、文件留着。

**其他取舍**：
- 按 id 定位分叉点，不比 `createdAt`（导入的消息可能撞同一毫秒）
- 分叉点找不到时**直接失败，不降级成整段复制**——否则用户以为只保留到这条，实际拿到全部历史
- 标题在事务内计算（连点两次分叉时，两次的「已有分支」查询不会都读到空集）
- 分支不继承置顶/归档（用户分出来是想继续聊，继承了会突然插到列表顶部或落进归档）
- 整个操作在一个 `withTransaction` 里，避免复制一半留下残废会话

### 4.5 每日提醒

详细方案见 `docs/主动关怀与每日提醒方案.md`，这里只记**实现结论与踩坑**。

**调度**：AlarmManager `setExactAndAllowWhileIdle` + **串行排下一次**（任一时刻只有一个待触发闹钟）。

不用 WorkManager：`PeriodicWorkRequest` 的设计目标是「保证执行，不保证时刻」，Doze 下会推迟几十分钟到几小时。「中午 12:40 让你喘口气」14:20 才到，性质就从关怀变成打扰。

不用「一次排三个」：延迟后会撞车（早上 09:50 才到、中午 12:40 又到）、跨天要重算三份、改设置要 cancel 三份。

**默认时刻**：早 08:30 / 中 12:40 / 晚 21:30，存「当天第几分钟」（`Int` 0–1439），不存 `"08:30"` 字符串。

**文件**（`reminder/` 7 个）：

| 文件 | 职责 |
|---|---|
| `ReminderSlot.kt` | 三时段枚举（bit 掩码）+ 15 条文案 |
| `ReminderScheduler.kt` | `nextTrigger` / 排程 / 精确权限降级 / `ensureScheduled` |
| `ReminderReceiver.kt` | 触发入口（`exported=false`） |
| `ReminderSystemReceiver.kt` | BOOT_COMPLETED / TIME_SET / TIMEZONE_CHANGED / MY_PACKAGE_REPLACED |
| `ReminderNotifier.kt` | 单渠道 + 单通知 id |
| `ReminderRuntime.kt` | 高频态（SharedPreferences），不写 StoreRoot |
| `ReminderPermissions.kt` | 通知 / 精确闹钟 / 厂商自启动 |

**权限**（Manifest）：
```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" android:maxSdkVersion="32" />
<uses-permission android:name="android.permission.USE_EXACT_ALARM" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
```
两个精确闹钟权限用 `maxSdkVersion` 分工：Android 12 走用户可撤销的特殊权限，13+ 安装即授予（`USE_EXACT_ALARM` 在 Play 上仅限闹钟/日历类应用，但本项目自分发不上架）。

> ### ⚠️ 红线 7：没有通知权限会让功能被自动关掉
>
> 发不出去 → `lastSentAt` 不变 → 下次闹钟又判「上次没看」→ `streak` 反复累加 → 冲到 12 **自动关闭**。用户会莫名发现「提醒自己没了」。
>
> 修法：忽略判定后立刻把 `lastSentAt` 清零，表示「这条已结算」。验证：连续 20 次无权限，`streak` 保持 0。

> ### ⚠️ 红线 8：通知小图标不能用自适应图标
>
> `mipmap/ic_launcher` 是自适应图标，通知栏会把它当 alpha 遮罩整体着色，渲染成**一个白方块**。
>
> 必须用纯白剪影：`res/drawable/ic_notification.xml`。

> ### ⚠️ 红线 9：降频不能锁住用户的配置
>
> 原来 `masterOn = reminderEnabled && !quieted`，降频后早/中时段开关变灰，用户既不能关也不能改时间——等于功能被接管。
>
> 改成降频只影响「会不会发」，不锁配置，并在页面上写明「改时间不解除降频，要恢复点按钮」。

**其他设计**：
- **时段随 Intent 传给 receiver，不从当前时间反推**——闹钟延迟几十分钟很常见，反推会把「早上那条」判成「中午那条」，掩码置错位
- **发不出去时不置掩码**——置了当天就永远收不到；不置则用户一旦开权限，下条闹钟还能补
- **通知 id 复用 1001**——未读不累积，晚上看到的是最新一条而非三条叠一起
- **`IMPORTANCE_DEFAULT` 不用 HIGH**——横幅打断当前操作，对「随便聊聊」的提醒越权了
- **不用 `setBypassDnd`**——尊重用户勿扰设置
- **降频节奏约 8 天**：2 天三条没理 → 降频只留晚上 → 再 6 天不看 → 关闭
- **忽略判定后要等下次闹钟才结算**，所以凑够 6 次忽略需要第 7 次触发（off-by-one 是正确语义）

**三重自愈**（厂商省电是最大风险）：
1. `MindIsleApp.onCreate`
2. `MainActivity` 的 `ON_RESUME`（**主要路径**：只要一天开过一次 App 就恢复）
3. 系统广播（重启 / 改时间 / 改时区 / 升级）

应用被 force-stop 后闹钟全清且 `BOOT_COMPLETED` 不再投递——**代码层无解**，只能靠第 2 条 + 引导用户开自启动白名单，且**不要向用户承诺准点**。

---

## 五、既有功能的关键实现要点

### 5.1 三协议适配（最容易出事的模块）

`ChatApi.kt` 支持三套协议，差异集中在这几处：

| | OpenAI chat/completions | OpenAI Responses | Anthropic messages |
|---|---|---|---|
| 端点 | `/v1/chat/completions` | `/v1/responses` | `/v1/messages` |
| tools 结构 | 嵌套 `{type, function:{name,…}}` | **扁平** `{type, name, …}` | `{name, input_schema}` |
| 图片 | `image_url` + base64 | `input_image` | `{type:"image", source:{…}}` |

> ### ⚠️ 红线 10：tools 400 的根因不是格式
>
> 曾经连续 3 轮误判（先怪嵌套/扁平格式、再怪模型不支持）。真正根因是两条：
> 1. **`deepseek-v4-*` 默认开启思考模式**，思考模式下 `tool_choice` 取 `required` 或指定函数直接 400 → 显式传 `thinking:{type:"disabled"}`
> 2. **携带 tools 的请求，后续每轮必须完整回传 `reasoning_content`**，否则 400
>
> 格式梯度（`Format` 枚举 6 档）只是兜底。**报错归因不要猜，先查官方文档的模型限制。**

### 5.2 生图

- 静态图返回 `url`、GIF 返回 `b64_json`，**两者都要兼容**；用文件头魔数嗅探真实格式，不盲信 `format` 字段
- 图片只存路径不存 Base64（避免几十 MB 撑爆 Room）
- 帧数锁死 16、GIF 固定 1024×1024
- 超 200 张自动删最老
- **Compose 里永远不要手动 `recycle()` 用于绘制的 bitmap**——`BitmapPainter` 会把 bitmap 交给 RenderNode 异步绘制，回收后下一帧崩（`Canvas: trying to use a recycled bitmap`）。minSdk 26 起像素内存由 GC 管理，失去引用即回收。

### 5.3 OSS 备份

- **只写不读**：只有 PutObject / AppendObject，**没有任何下载逻辑**。换手机时数据在 OSS 上但装不回来——这是已知功能空洞
- 路径 `{prefix}/{device}/{标题}_{convId8}/chat.jsonl` + `images/{sha}.ext`
- 设备隔离用 `sha256(ANDROID_ID)`（卸载重装不变），不用自生成 UUID
- 事件流而非快照：`meta/msg/edit/del/att/del_conv` 六种事件，回放可还原任意时刻
- 手写 V4 签名，不引官方 SDK（会把 okhttp 版本钉死）
- **CanonicalRequest 的 CanonicalHeaders 后必须三个连续 `\n`**，少一个全部 403
- AK/SK 构建期 AES-GCM 加密后才进 BuildConfig（明文编进 classes.dex 会被 `strings | grep LTAI` 提取）

### 5.4 语音朗读

Edge TTS 免费方案。**最脆弱的一环是 `Sec-MS-GEC` 鉴权令牌**（微软 2026-10-13 从 v1 换成 v2 定制混淆算法），已从 edge-tts 7.4.2 逐行移植到 `audio/SecMsGec.kt`。

移植两个坑：
- Kotlin `%` 对负数返回负值，Python 返回非负 → 必须 `Math.floorMod`
- 不能用 `Int.toLong() * 0x100000001L` 模拟 32 位旋转（符号扩展 + 溢出）→ 必须 `Integer.rotateRight`

### 5.5 更新检查

- CI tag 是 `v1.3.0-build.48`，`versionName` 不常变，**build 号才是真递增**
- 比较顺序：先比 `versionName` 语义版本，相同再比 build
- build 号两边统一用 **git 提交数**（`git rev-list --count HEAD`），CI 需 `fetch-depth: 0`
- 下载 URL 三级兜底：assets 直链 → 拼 tag 直链 → `html_url`

---

## 六、跨模块约定与红线汇总

### 6.1 Kotlin / Compose

| 红线 | 说明 |
|---|---|
| **属性声明顺序** | ViewModel 里 `init` 调用的字段必须声明在 `init` **上方**。Kotlin 按声明顺序初始化，`init` 执行时后面的字段还是 null → NPE。**编译期不报错**，只有运行时炸。本项目踩过（启动即闪退）。 |
| **不手动 recycle bitmap** | 见 §5.2 |
| **`collectAsStateWithLifecycle()` 对普通 Flow 必须传 `initialValue`** | 否则编译不过 |
| **Composable 里不能调 suspend** | 需要读配置时用 `root.value`（StateFlow），不要 `store.snapshot()` |
| **长面板要 `verticalScroll`** | 见红线 3 |
| **`const val` 不能用 `trimIndent()`** | |

### 6.2 数据

| 红线 | 说明 |
|---|---|
| **迁移逐字对齐 + 实测** | 见红线 1 |
| **REPLACE 主键冲突** | 见红线 5 |
| **`ensureSkills` 同步新字段** | 见红线 2 |
| **高频态不进 StoreRoot** | 见 §2.2 |
| **计数型状态要「结算」** | 任何「累计 N 次后触发动作」的计数，其基准时间戳用完必须清零。否则某个外部条件不满足时（如没通知权限导致没发出去），同一件事会被反复计数，最终误触发动作。见红线 7 |
| **注入 tools 时想清楚要不要关思考** | 带 `tools` 且默认档是 `FULL` 会发 `thinking:disabled`，DeepSeek 的思考模式会被静默关闭，回复质量下降且用户无感知。只在「网关强制要求关思考才接受 tools」时才关。见红线 4 |

### 6.3 构建 / CI

| 红线 | 说明 |
|---|---|
| **并行开发时不要用精确路径 `git add`** | 会漏提交别人的依赖导致 CI 失败。先 `git status` 看清，或 `git add -A` 但确认无他人删除 |
| **`gradlew` 权限位** | 从 Windows 提交时是 644，需 `git update-index --chmod=+x gradlew` |
| **`settings.gradle.kts` 镜像** | 本地用阿里云、CI 用官方源，靠 `System.getenv("CI")` 判断 |
| **`build.gradle.kts` 里 `java.*` 被占用** | 必须顶部 `import`，不能写全限定名 |

### 6.4 本机构建（环境有坑）

本机 `env` 总量约 35KB，超过 Windows 32KB 限制，直接 `./gradlew` 会报 `xargs: environment is too large for exec`。必须精简环境：

```bash
cd "D:/home/app-agent/MindIsle" && env -i \
  HOME=/c/Users/ww \
  PATH="/c/Users/ww/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/bin:/usr/bin:/bin:/d/andtools/jdk17/jdk-17.0.2/bin" \
  JAVA_HOME=/d/andtools/jdk17/jdk-17.0.2 \
  ANDROID_HOME=/d/andtools/sdk \
  ANDROID_SDK_ROOT=/d/andtools/sdk \
  SYSTEMROOT="C:/Windows" \
  TEMP="C:/Users/ww/AppData/Local/Temp" \
  TMP="C:/Users/ww/AppData/Local/Temp" \
  GRADLE_USER_HOME=/c/Users/ww/.gradle \
  gradle :app:assembleDebug :app:testDebugUnitTest --offline
```

工具链位置：JDK `D:/andtools/jdk17/jdk-17.0.2`、SDK `D:/andtools/sdk`。

---

## 七、验证现状

### 7.1 已做的

- 每轮改动都跑 `:app:assembleDebug` + `:app:testDebugUnitTest`
- DB 迁移用 Python sqlite3 建旧库 + 灌真实数据 + 断言（v9→v10、v10→v11）
- 主键冲突用对照实验证明（错误做法父会话归零）
- 降级链用模拟验证终止性（不重复档位、不死循环）
- 排程逻辑 9 项边界（跨天/恰好等于/乱序/全关/降频）
- 提醒状态机 9 项（掩码去重/跨天清零/无权限不置掩码/忽略累加/自动关闭）
- 打包后用 `aapt2 dump` 确认权限、receiver `exported`、图标已入包

### 7.2 ⚠️ 长期约束：没有真机验证

这是本项目最大的风险。所有交付只保证「编译通过 + 单测通过 + 逻辑推演正确」，**没有一次真机回归**。

接手者如果要验证，按优先级：

1. **升级路径**：装旧包 → 聊几条 → 覆盖装新包 → 确认历史还在、图片还在（唯一会丢数据的风险点）
2. **通知能否真正弹出**（设置页有「立即发一条试试」按钮）
3. **提醒在小米/vivo 熄屏后是否准点**、重启后是否恢复、force-stop 后再开能否恢复
4. **DeepSeek 真实工具调用**（`remember_fact` 的 arguments 分片拼接、`THINKING_AUTO` 档在真实网关是否 400）
5. 三协议各试一次 tools 结构
6. 分叉后删父会话，分支里的图是否还在

### 7.3 已知未完成

| 项 | 说明 |
|---|---|
| OSS 备份恢复 | 只有写，没有读。换机装不回来 |
| 提醒阶段二/三 | 文案从最近会话取材、基于记忆个性化（见方案文档 §8） |
| 记忆自动抽取 | 目前只有工具调用 + 手动，没有后台抽取 |
| 生图额度告警 | `UsageApiClient` 有查额度能力，但没做阈值提醒 |

---

## 八、接手路径建议

1. **先读本文 §六「红线汇总」**——这 10 条是踩过的坑，能省掉最痛的一轮
2. 跑一次构建（用 §6.4 的命令），确认环境通
3. 按 `data/model/Models.kt` → `data/db/` → `data/repo/ChatRepository.kt` → `vm/ChatViewModel.kt` → `ui/screens/ChatScreen.kt` 的顺序读主链路
4. 改功能前先 `grep` 目标字段/方法的所有使用点，这个工程的耦合比文件数看起来的更紧（尤其 `AppSettings` 和 `ensureSkills`）
5. 提交信息写得详细些——本仓库的 commit message 承担了一部分「决策记录」职责，`git log` 是可读的
