# 心屿 MindIsle

个人自用的 Android AI 陪伴应用。原生 Kotlin + Jetpack Compose，数据全部本地存储。

> **接手开发请先读 [`docs/PRD.md`](docs/PRD.md)** —— 产品说明、数据模型、10 条踩坑红线、验证现状都在那里。本文只做概览。

当前版本：**1.3.0**（versionCode 19）· DB v11 · 79 个 Kotlin 文件 / 约 2.5 万行

## 功能

### 对话

- **三协议**：OpenAI 兼容（`/v1/chat/completions`）、OpenAI Responses API（`/v1/responses`，grok 等）、Anthropic 原生（`/v1/messages`）
- **多服务商 / 多模型**：可拉取模型列表多选，每个模型独立配置上下文窗口（支持 1M）、最大输出、温度
- **流式对话**：SSE 逐字输出、可中断、可重试、Markdown 渲染、代码块复制、消息编辑/删除/重新生成
- **上下文管理**：按模型窗口动态裁剪历史，实时 token 估算
- **多模态图片输入**：模型开启「支持图片输入」后可在聊天里附加图片，三种协议均以 Base64 内联发送，不上传任何服务器
- **历史导入**：ChatGPT 官方导出 `conversations.json`、通用 JSON、纯文本（`我：` / `AI：` 格式）

### 角色与技能

- **角色系统**：6 个内置角色（心屿、情绪梳理师、关系参谋、编程搭子、文字打磨、空白对话），可自定义头像 / 提示词 / 开场白 / 温度
- **技能系统**：25 个内置技能，分情感 / 关系 / 思维 / 安全 / 实用 / 通用 6 类，支持 Markdown 导入自定义技能
- **按角色预选技能**：创建会话时自动铺上该角色的推荐组合（危机识别默认挂在陪伴类和梳理类角色上）
- **技能冲突检测**：挂上互相抵消的技能时提示并可一键取舍，单会话上限 5 个

### 生图

- 文生图 / 图生图 / 16 帧 GIF，4K 画布
- **AI 可主动画图**：模型通过 `generate_image` 工具调用，图片作为独立气泡追加
- 独立生图 Key（与聊天服务商分开）

### 记忆（用户画像）

- AI 在聊天中判断某句话值得长期记住时自动记下（`remember_fact` 工具，静默不打断）
- 设置页可查看 / 编辑 / 单条关闭 / 删除，也可手动添加
- 按「近况 / 重要的人 / 偏好 / 基本画像 / 其他」分组，最多注入 40 条

### 对话分支

- 从会话任意位置分叉出新会话，保留分叉点之前的全部历史，之后两条线独立发展
- 入口：标题菜单「复制为新会话」、长按消息「从这条分叉」

### 语音朗读

- Edge TTS 免费方案，13 个可用中文音色
- 流式分句 → 串行合成 → 串行播放，可打断

### 每日提醒

- 早 / 中 / 晚各一条，默认 08:30 / 12:40 / 21:30，可逐个改时间与开关
- AlarmManager 精确闹钟，三重自愈（启动 / 回前台 / 系统广播）
- 连续忽略自动降频（约 8 天从降频到关闭），绝不反复骚扰

### 其他

- **OSS 备份**：聊天与图片增量备份到阿里云 OSS（**只写不读**，恢复功能未实现）
- **检查更新**：对比 GitHub Releases 的 versionName + build 号，跳浏览器下载
- **安全**：API Key 由 Android Keystore AES-256-GCM 加密，对话存 Room 本地库，内置 OSS 凭证构建期加密

## 构建

### 本地

需要 JDK 17 + Android SDK 35。

```bash
# 在项目根目录创建 local.properties
echo "sdk.dir=/path/to/android-sdk" > local.properties

./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

> **Windows 下若报 `xargs: environment is too large for exec`**：环境变量总量超过 32KB 限制，需用精简环境调用 gradle。完整命令见 [`docs/PRD.md` §6.4](docs/PRD.md)。

### GitHub Actions

推送到 `main` 分支即自动构建，在 Actions 页面的 Artifacts 下载 `MindIsle-debug-apk`，同时发布 Release。

需要配置的 Secrets：`MINDISLE_OSS_BUCKET` / `_REGION` / `_ENDPOINT` / `_AK` / `_SK`（内置备份凭证）、`MINDISLE_KEYSTORE_B64`（固定签名，缺了会导致 CI 包无法覆盖安装本地包）。未配置也能构建，只是不带内置凭证。

## 使用

1. 首次打开 → 有新人引导，也可跳过
2. 设置 → 服务商与模型 → 添加服务商，填 Base URL（如 `https://api.openai.com`）+ API Key
3. 点「从服务商拉取模型列表」→ 勾选要用的模型 → 确定
4. 点任意模型可单独设置上下文窗口、最大输出、温度
5. 返回首页 → 右下角「新对话」→ 选角色、模型、技能 → 开始聊

## 环境

- minSdk 26（Android 8.0）
- targetSdk 35
- 优先适配小米澎湃 OS / HyperOS 与 vivo OriginOS（V2528A / S50，Android 14，代码层适配，**需实机回归**）

OriginOS / HyperOS 相关适配点：

- 边到边显示：在 `enableEdgeToEdge()` 基础上按应用实际深浅色同步状态栏与手势导航条图标明暗，避免应用内切换主题后图标不可见
- 字体缩放：TextStyle 保持 `sp` 跟随系统，同时把 `fontScale` 限制在 1.2 以内，降低 OEM 超大字体导致固定高度列表截断的概率
- 输入法：`adjustResize` 配合 Compose 的 `imePadding()`，兼容中文输入法与全面屏手势
- 后台管控：熄屏后会限制后台，提醒闹钟可能被推迟或清掉，靠「每次打开 App 重排」自愈 + 引导用户开自启动

## 文档

| 文件 | 内容 |
|---|---|
| [`docs/PRD.md`](docs/PRD.md) | **主文档**：产品说明、数据模型、功能实现要点、10 条红线、验证现状 |
| [`docs/主动关怀与每日提醒方案.md`](docs/主动关怀与每日提醒方案.md) | 提醒功能的选型对比与完整方案（含阶段二/三路线图） |
| [`docs/TTS-语音朗读方案.md`](docs/TTS-语音朗读方案.md) | 语音朗读的方案与选型 |
| [`docs/语音朗读实现说明.md`](docs/语音朗读实现说明.md) | 语音朗读的实际实现与踩坑 |

## 已知未完成

- OSS 备份**只有写没有读**，换手机装不回来
- 提醒的文案取材与个性化（阶段二/三）
- 记忆的后台自动抽取（目前只有工具调用 + 手动）
- 生图额度告警

## 注意

**本项目长期没有真机验证**，所有交付只保证编译通过 + 单元测试通过 + 逻辑推演正确。改动前请务必阅读 `docs/PRD.md` 的红线部分。
