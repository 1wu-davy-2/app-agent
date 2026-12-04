# 心屿 MindIsle

个人自用的 Android AI 陪伴应用。原生 Kotlin + Jetpack Compose，数据全部本地存储。

## 功能

- **多服务商 / 多模型**：支持 OpenAI 兼容协议、OpenAI Responses API（`/v1/responses`，grok 等）与 Anthropic 原生协议，可拉取模型列表多选，每个模型独立配置上下文窗口（支持 1M）、最大输出、温度
- **角色系统**：内置 6 个角色（心屿陪伴、情绪梳理师、关系参谋、编程搭子、文字打磨、空白对话），可自定义头像 / 提示词 / 开场白 / 温度
- **技能系统**：9 个内置技能（深度倾听、认知重构、边界感提醒、危机识别、苏格拉底提问、落地行动、叙事陪伴、深夜模式、话术翻译），支持 Markdown 导入自定义技能
- **多模态图片输入**：模型开启「支持图片输入」后可在聊天里附加图片，三种协议均以 Base64 内联在同一请求发送，图片不上传任何服务器
- **流式对话**：SSE 逐字输出、可中断、可重试、Markdown 渲染、代码块复制、消息编辑/删除/重新生成
- **上下文管理**：按模型窗口动态裁剪历史，实时 token 估算
- **历史导入**：ChatGPT 官方导出 `conversations.json`、通用 JSON、纯文本（`我：` / `AI：` 格式）
- **安全**：API Key 由 Android Keystore AES-256-GCM 加密，对话存 Room 本地库

## 构建

### 本地

需要 JDK 17 + Android SDK 35。

```bash
# 在项目根目录创建 local.properties
echo "sdk.dir=/path/to/android-sdk" > local.properties

./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

### GitHub Actions

推送到 `main` 分支即自动构建，在 Actions 页面的 Artifacts 下载 `MindIsle-debug-apk`。

## 使用

1. 首次打开 → 设置 → 服务商与模型 → 添加服务商
2. 填 Base URL（如 `https://api.openai.com`）+ API Key
3. 点「从服务商拉取模型列表」→ 勾选要用的模型 → 确定
4. 点任意模型可单独设置上下文窗口、最大输出、温度
5. 返回首页 → 右下角「新对话」→ 选角色、模型、技能 → 开始聊

## 环境

- minSdk 26（Android 8.0）
- targetSdk 35
- 优先适配小米澎湃 OS / HyperOS 与 vivo OriginOS（V2528A / S50，Android 14，代码层适配，需实机回归）

OriginOS 相关适配点：

- 边到边显示：在 `enableEdgeToEdge()` 基础上按应用实际深浅色同步状态栏与手势导航条图标明暗，避免应用内切换主题后图标不可见
- 字体缩放：TextStyle 保持 `sp` 跟随系统，同时把 `fontScale` 限制在 1.2 以内，降低 OEM 超大字体导致固定高度列表截断的概率
- 输入法：`adjustResize` 配合 Compose 的 `imePadding()`，兼容中文输入法与全面屏手势

