# 心屿 MindIsle · AI 文本转语音朗读方案

> 目标：把 AI 回复的文本实时转成语音并外放，做成"它在跟你说话"的陪伴感，而不是"点一下听一段录音"。
>
> 结论：**可行，且不需要改数据库、不需要重构对话链路。** 核心工作量在一个分句器 + 一个串行 TTS 队列 + 一个播放器，约 2.5 天可做到可用。

---

## 一、当前项目盘点（决定方案边界）

| 现状 | 对 TTS 的影响 |
|---|---|
| Kotlin + Compose，minSdk 26 / targetSdk 35 | media3 / AudioTrack 全部可用；Android 14 前台服务需声明类型 |
| 已有 `Provider`（baseUrl + Keystore 加密的 apiKeyEnc） | **TTS 可以复用现有服务商的 Key**，用户不用二次填 |
| `ChatApi.stream()` 返回 `Flow<StreamEvent>`，Delta 逐字到达 | 天然适合做"边生成边朗读"，不用等全文 |
| `ChatViewModel` 用 `StringBuilder` 累积 + 40ms 节流刷新 | 在同一个 Delta 分支里并联一条语音管道即可，零侵入 |
| `StoreRoot` 是 kotlinx.serialization + 全字段默认值 | 加一个 `tts` 字段**不需要 Room migration**，旧配置自动兼容 |
| 无任何音频依赖 | 需要新增 media3，仅此一项新依赖 |
| README 写"数据全部本地存储" | 引入云端 TTS 后措辞要改：文本会发给第三方合成服务 |

---

## 二、业界 Agent 是怎么做的（三种路线）

| 路线 | 代表 | 原理 | 适不适合本项目 |
|---|---|---|---|
| **端到端 Speech-to-Speech** | ChatGPT 语音模式、Gemini Live | 音频进、音频出，中间不落文本 | ❌ 不可控、不可审计、贵，且需要模型原生支持 |
| **文本 LLM + 流式 TTS 分句流水线** | 豆包、Kimi、Character.AI、LobeChat、Open WebUI、Cursor 朗读 | 文本增量 → 按标点切句 → 逐句合成 → 队列播放 | ✅ **主流做法，也是本方案** |
| 整段合成后播放 | 早期浏览器插件、部分阅读器 | 等全文结束一次性合成 | ⚠️ 只做兜底/手动朗读 |

**业界共识的四条**（ChatTTS 对话引擎、百度/阿里的流式 TTS 工程实践里反复提到）：

1. **按语义单元切分**——切在标点/停顿处，绝不从词中间切
2. **首包优先调度**——第一句合成完就开播，不等全文
3. **播放端缓冲**——吸收网络抖动，避免掏空队列后断音
4. **可打断**——用户插话时立刻清空缓冲并停播，否则新旧语音重叠

本方案完全按这四条设计。

---

## 三、架构

```
对话 SSE ──delta──► 分句器 ──完整句──► TTS 队列(串行,预取1) ──音频──► 播放器 ──► 扬声器
                      │                     │
                   Markdown 清洗          打断/取消 ──► 清空并停播
```

三条设计原则：

1. **单向上游驱动**：语音管道只吃 `StreamEvent.Delta`，不反向影响对话链路。关掉朗读 = 不启动这条管道，对话零影响。
2. **串行队列 + 预取 1 句**：绝不并发打 TTS 接口（会 429，也会让音频乱序）。同时预取下一句，保证句间不断档。
3. **状态全在内存**：播放进度、当前句、缓存句柄都放 ViewModel，不落 Room，**不改 `MessageEntity`**。

---

## 四、协议选型：两种协议就够

原本想只做 OpenAI Speech 一种，但既然主力是 Azure / Google（免费），就得再加一种。**最终只需要两个 adapter**：

| Provider | 协议 | 端点 | 认证 |
|---|---|---|---|
| **Azure** | Azure REST | `POST https://{region}.tts.speech.microsoft.com/cognitiveservices/v1` | `Ocp-Apim-Subscription-Key` |
| **Google** | Google REST | `POST https://texttospeech.googleapis.com/v1/text:synthesize?key={key}` | `X-Goog-Api-Key` 或 OAuth |
| OpenAI / 硅基流动 / 中转站 | OpenAI Speech | `POST {baseUrl}/v1/audio/speech` | `Bearer` |

统一抽象成一个接口，三种实现：

```kotlin
interface TtsEngine {
    suspend fun synthesize(text: String, voice: String, speed: Float): Result<ByteArray>
}

class OpenAiTtsEngine(...) : TtsEngine    // 硅基流动 / OpenAI / 中转站
class AzureTtsEngine(...) : TtsEngine     // Azure F0（推荐主力）
class GoogleTtsEngine(...) : TtsEngine    // Google Cloud
class SystemTtsEngine(...) : TtsEngine    // 系统 TTS 兜底
```

### Azure 请求（主力）

```http
POST https://eastasia.tts.speech.microsoft.com/cognitiveservices/v1
Ocp-Apim-Subscription-Key: {key}
Content-Type: application/ssml+xml
X-Microsoft-OutputFormat: audio-24khz-48kbitrate-mono-mp3

<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>
  <voice name='zh-CN-XiaoxiaoNeural'>
    <prosody rate='0%' pitch='0%'>今天是不是有点累？</prosody>
  </voice>
</speak>
```

返回直接是 MP3 二进制。音色名就是 Edge 里那些：`zh-CN-XiaoxiaoNeural`（晓晓）、`zh-CN-YunxiNeural`（云希）、`zh-CN-YunyangNeural`（云扬）、`zh-CN-XiaoyiNeural`（晓伊）。

> Azure 走 SSML，天然支持 `<break time='300ms'/>` 控制停顿、`<prosody>` 调语速音高、`<phoneme>` 校正多音字——这比 OpenAI 的 `instructions` 更精确可控。

### Google 请求（超额备用）

```http
POST https://texttospeech.googleapis.com/v1/text:synthesize
X-Goog-Api-Key: {key}
Content-Type: application/json

{
  "input": { "text": "今天是不是有点累？" },
  "voice": { "languageCode": "cmn-CN", "name": "cmn-CN-Wavenet-A" },
  "audioConfig": { "audioEncoding": "MP3", "speakingRate": 1.0 }
}
```

注意返回是 JSON，音频在 `audioContent` 字段里，是 **base64**，需要解码。

### OpenAI Speech（可选）

```http
POST {baseUrl}/v1/audio/speech
Authorization: Bearer sk-xxx

{
  "model": "gpt-4o-mini-tts",
  "input": "今天是不是有点累？",
  "voice": "nova",
  "response_format": "mp3",
  "speed": 1.0,
  "instructions": "温柔、语速稍慢，像在安慰人"
}
```

→ 响应体直接是音频二进制（`audio/mpeg`）。

阿里云百炼、火山引擎、腾讯云的原生 TTS 是 WebSocket 私有协议，先不碰；需要时按 `TtsEngine` 再加一个实现，上层流水线完全不用改。

### 选型：先白嫖免费额度，超了再付费

按 **一条回复 300 汉字**、每天 30 条 ≈ **27 万字符/月** 估算：

| 服务 | 免费额度 | 超额单价 | 27 万字/月实付 | 音色 | 备注 |
|---|---|---|---|---|---|
| **Azure F0** ⭐ | **50 万字符/月** | $15/百万字符 | **¥0** | 晓晓、云希、云扬 | **= Edge 音色，官方 API** |
| **Google Cloud** | **400 万字符/月** | $4/百万字符 | **¥0** | cmn-CN-Wavenet-A/B/C/D | 额度最慷慨，音色偏播报 |
| 硅基流动 CosyVoice2 | 新用户送 ¥14–16 | 按字节计 | ~¥20–30 | 8 个中文音色 | 情感表现好 |
| 阿里云 cosyvoice-v3.5-flash | 新用户 100 万字符 | 1 元/万字符 | ~¥27 | 中文自然度高 | |
| 腾讯云 TTS | 新用户 800 万字符 | 0.75 元/万字 | ~¥21 | 380+ 音色 | |
| OpenAI gpt-4o-mini-tts | 无 | $0.015/分钟 | ~¥130 | 13 音色 | 可用 instructions 控情绪 |
| 系统 TextToSpeech | 无限 | ¥0 | **¥0** | 手机厂商引擎 | 离线，音质看机型 |
| Edge TTS（非官方） | 无限 | ¥0 | ¥0 | = Azure 音色 | ⚠️ 见下方风险 |

**推荐组合（三层降级）**：

1. **主力：Azure F0** —— 和 Edge 一模一样的音色，但是官方 API，50 万字符/月免费，且免费层就是 1 并发，正好匹配串行队列
2. **超额：Google Cloud** —— 400 万字符/月，是 Azure 的 8 倍，$4/百万字符（超额部分 27 万字也就 ¥1.4）
3. **兜底：系统 TextToSpeech** —— 完全离线，没网没 Key 也能出声

> 两家免费层都**需要绑卡但额度内不扣费**。Google 新账号另送 $300 试用额度。

### 关于 Edge TTS：可以接，但别当主力

Edge 的音色（晓晓/云希/云扬）本质上就是 **Azure 神经网络语音**，Edge 只是微软给浏览器用的免费入口。

**但它是非官方接口，2026-10-13 出过事故**：微软加强 `Sec-MS-GEC` 令牌校验，所有 edge-tts ≤ 7.2.x 全线 `403 Forbidden`，直到 7.3.0 支持 v2 令牌、7.3.1 修了非英文区域日期解析才恢复。

结论：

- ✅ 可以作为一个**「零配置、不填 Key 也能出声」的兜底选项**（协议是 WebSocket，需自己实现握手 + 令牌生成，约 150 行）
- ❌ **不能当主力**——微软随时可以再改一次，你的 App 就得跟着发版
- 既然 Azure 用完全一样的音色、还是官方 REST API、还免费 50 万字符，**没有理由优先选 Edge**

### 端侧离线方案：能做，但对话场景不划算

sherpa-onnx 可以在 Android 上跑 Kokoro / Piper / VITS（已有 VoxSherpa 等开源实现可参考），但实测性能是关键：

| 设备档位 | Kokoro-82M | Piper / VITS |
|---|---|---|
| 旗舰（骁龙 8 Gen 3） | 合成 1 分钟音频需 20–40 秒 | ~5 秒 |
| 中端 8 核 | 60–90 秒 | ~10 秒 |
| 低端 6 核 | **2–3 分钟** | ~20 秒 |

- **Kokoro 合成速度慢于实时**，边生成边播会严重堆积，对话场景不可用
- **Piper 够快**，但中文音质明显弱于 Azure/Google
- 还要额外背 70–200MB 模型体积，APK 从 19MB 涨到 200MB+

**只有一种情况值得做**：要求完全离线、或长期流量成本极度敏感。那时选 **Piper（不是 Kokoro）**。

> ⚠️ OpenAI 已公告 `gpt-4o-mini-tts` 于 **2027-01-06 下线**，这也是把协议抽象出来、别把模型名写死的另一个理由。

---

## 五、数据结构（不破坏现有配置）

`StoreRoot` 追加一个字段即可，旧 JSON 反序列化自动用默认值，**无需迁移**：

```kotlin
@Serializable
data class TtsConfig(
    val enabled: Boolean = false,
    /** openai | azure | google | system —— 决定用哪个 TtsEngine */
    val engine: String = "azure",
    /** inherit = 复用某个对话 Provider 的 baseUrl 与 Key（仅 openai 引擎有意义） */
    val mode: String = "custom",
    val providerId: String = "",            // mode=inherit 时指向 Provider.id
    val baseUrl: String = "",
    val apiKeyEnc: String = "",             // 走 SecretBox 加密，与现有 Provider 一致
    /** Azure 区域，如 eastasia / eastus / southeastasia */
    val azureRegion: String = "eastasia",
    val model: String = "",
    val voice: String = "zh-CN-XiaoxiaoNeural",
    val speed: Float = 1.0f,
    val format: String = "mp3",             // mp3 | pcm
    /** 每条 AI 回复自动朗读；false 则只在点喇叭时播 */
    val autoSpeak: Boolean = true,
    /** 回复超过 N 字时不自动播，避免烧额度 */
    val autoSpeakMaxChars: Int = 600,
    val cacheEnabled: Boolean = true,
    /** 本月已合成字符数，用于额度预警（每月 1 日重置） */
    val usedCharsThisMonth: Int = 0,
    val usageResetAt: Long = 0L,
)

@Serializable
data class StoreRoot(
    // ... 原有字段
    val tts: TtsConfig = TtsConfig(),       // ← 只加这一行
)
```

角色级音色覆盖：`Role` 加 `ttsVoice: String = ""`（空 = 用全局）。这样"心屿陪伴"是温柔女声、"编程搭子"是沉稳男声。

---

## 六、核心实现

### 6.1 分句器（决定听感，最值得打磨）

**必须清洗 Markdown**——直接丢给 TTS 会念出"星号星号""反引号"。这是最容易漏的坑。

```kotlin
package com.mindisle.app.audio

class SentenceSplitter(
    private val minLen: Int = 6,      // 太短不切，"嗯。"单独合成会很碎
    private val softMax: Int = 40,    // 超过这个长度允许在逗号处切
    private val hardMax: Int = 120,   // 硬上限，防止一口气念不完
) {
    private val buf = StringBuilder()
    private var inFence = false       // ``` 代码块状态机

    private val strong = charArrayOf('。', '！', '？', '!', '?', '；', ';', '…', '\n')
    private val soft = charArrayOf('，', '、', '：', ':', ',')
    private val trailing = charArrayOf('”', '’', '"', '\'', '）', ')', '」', '』', '】', '》')

    /** 喂入增量文本，返回本次可送去合成的完整句 */
    fun feed(delta: String): List<String> {
        buf.append(delta)
        val out = mutableListOf<String>()
        while (true) {
            val cut = findCut(buf) ?: break
            val seg = buf.substring(0, cut)
            buf.delete(0, cut)
            speakable(seg)?.let(out::add)
        }
        return out
    }

    /** 流结束，吐出尾巴 */
    fun flush(): List<String> = buildList {
        speakable(buf.toString())?.let(::add)
        buf.clear()
    }

    fun reset() { buf.clear(); inFence = false }

    private fun findCut(s: CharSequence): Int? {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c in strong) {
                // 吞掉连续的标点与收尾引号括号，避免"！？"被切成两段
                var j = i
                while (j < s.length && (s[j] in strong || s[j] in trailing)) j++
                if (j >= s.length) {
                    // 停在缓冲区末尾：可能是"……"或"！？"还没写完，等下个 delta
                    if (j - i >= 2 && s.length >= minLen) return s.length
                    return null
                }
                if (j >= minLen) return j
                i = j
                continue
            }
            if (c in soft && i >= softMax) {
                var j = i + 1
                while (j < s.length && s[j] in trailing) j++
                return j
            }
            i++
        }
        if (s.length >= hardMax) {
            val win = s.substring(0, hardMax)
            val k = win.indexOfLast { it in soft }
            return if (k >= minLen) k + 1 else hardMax
        }
        return null
    }

    /** 去 Markdown、跳代码块、丢纯符号 */
    private fun speakable(raw: String): String? {
        if (raw.count { it == '`' } >= 2) inFence = !inFence
        if (inFence) return null                     // 代码块整段不念

        var t = raw
            .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")  // 链接留文字
            .replace(Regex("```[\\s\\S]*?```"), " ")             // 闭合代码块
            .replace(Regex("[`*_#>~|]"), "")
            .replace(Regex("^\\s*[-+*]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (t.none { it.isLetterOrDigit() }) return null          // 纯符号/emoji
        return t
    }
}
```

要点：

- **末尾不切**：标点正好落在 delta 边界时先等着，下个 delta 到了再切，避免"！"和"？"被拆成两段音频
- **代码块跳过**：念 `fun main()` 对陪伴场景毫无意义，直接静音
- **最小 6 字**：防止"嗯。""好的。"碎成一条条 0.3 秒的音频

### 6.2 TTS 请求（多引擎）

统一接口 + 四个实现，上层只认 `TtsEngine`：

```kotlin
package com.mindisle.app.data.remote

interface TtsEngine {
    suspend fun synthesize(text: String, voice: String, speed: Float): Result<ByteArray>
}

/** 硅基流动 / OpenAI / 各类中转站 */
class OpenAiTtsEngine(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val client: OkHttpClient = ChatApi.defaultClient(),
) : TtsEngine {
    override suspend fun synthesize(text: String, voice: String, speed: Float) =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject {
                    put("model", model)
                    put("input", text)
                    put("voice", voice)
                    put("response_format", "mp3")
                    put("speed", speed)
                }.toString()
                postJson(join(baseUrl, "/v1/audio/speech"), body) { it.header("Authorization", "Bearer $apiKey") }
            }
        }
}

/** Azure F0 —— 推荐主力，音色 = Edge */
class AzureTtsEngine(
    private val region: String,
    private val apiKey: String,
    private val client: OkHttpClient = ChatApi.defaultClient(),
) : TtsEngine {
    override suspend fun synthesize(text: String, voice: String, speed: Float) =
        withContext(Dispatchers.IO) {
            runCatching {
                // Azure 走 SSML，可顺便用 <break> 控制停顿
                val rate = ((speed - 1f) * 100).toInt()
                val ssml = """
                    <speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>
                      <voice name='$voice'><prosody rate='${rate}%'>${escapeXml(text)}</prosody></voice>
                    </speak>
                """.trimIndent()
                val req = Request.Builder()
                    .url("https://$region.tts.speech.microsoft.com/cognitiveservices/v1")
                    .post(ssml.toRequestBody("application/ssml+xml".toMediaType()))
                    .header("Ocp-Apim-Subscription-Key", apiKey)
                    .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
                    .header("User-Agent", "MindIsle")
                    .build()
                readAudio(client, req)
            }
        }
}

/** Google Cloud —— 返回 JSON，音频在 audioContent 里且是 base64 */
class GoogleTtsEngine(
    private val apiKey: String,
    private val languageCode: String = "cmn-CN",
    private val client: OkHttpClient = ChatApi.defaultClient(),
) : TtsEngine {
    override suspend fun synthesize(text: String, voice: String, speed: Float) =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject {
                    putJsonObject("input") { put("text", text) }
                    putJsonObject("voice") {
                        put("languageCode", languageCode)
                        put("name", voice)
                    }
                    putJsonObject("audioConfig") {
                        put("audioEncoding", "MP3")
                        put("speakingRate", speed)
                    }
                }.toString()
                val req = Request.Builder()
                    .url("https://texttospeech.googleapis.com/v1/text:synthesize")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .header("X-Goog-Api-Key", apiKey)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IOException("TTS 失败（HTTP ${resp.code}）${raw.take(200)}")
                    val b64 = Json.parseToJsonElement(raw).jsonObject["audioContent"]
                        ?.jsonPrimitive?.content ?: throw IOException("无 audioContent")
                    Base64.decode(b64, Base64.DEFAULT)
                }
            }
        }
}

/** 系统 TTS 兜底：离线、免费、无 Key */
class SystemTtsEngine(private val context: Context) : TtsEngine {
    override suspend fun synthesize(text: String, voice: String, speed: Float) =
        withContext(Dispatchers.IO) {
            runCatching {
                val out = File.createTempFile("sys_tts", ".wav")
                val tts = TextToSpeech(context) { /* 初始化回调 */ }
                // 用 synthesizeToFile 写 WAV，再读回字节
                val latch = CountDownLatch(1)
                tts.setLanguage(Locale.SIMPLIFIED_CHINESE)
                tts.setSpeechRate(speed)
                tts.synthesizeToFile(text, null, out, "mindisle")
                latch.await(15, TimeUnit.SECONDS)
                tts.shutdown()
                out.readBytes()
            }
        }
}
```

公共工具：

```kotlin
private fun readAudio(client: OkHttpClient, req: Request): ByteArray =
    client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
            val err = resp.body?.string().orEmpty().take(200)
            throw IOException("TTS 失败（HTTP ${resp.code}）$err")
        }
        resp.body?.bytes() ?: throw IOException("TTS 返回空音频")
    }

private fun escapeXml(s: String) = s
    .replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("'", "&apos;").replace("\"", "&quot;")
```

### 6.3 播放器

用 **media3 ExoPlayer**，不要自己写 AudioTrack。理由：音频焦点、耳机拔出自动暂停、蓝牙切换、来电打断、后台通知栏播放、变速播放，ExoPlayer 全部免费给你；AudioTrack 得全部自己实现，一个漏掉就是线上 bug。

```kotlin
// app/build.gradle.kts
implementation("androidx.media3:media3-exoplayer:1.5.1")
```

```kotlin
package com.mindisle.app.audio

@OptIn(UnstableApi::class)
class TtsPlayer(context: Context) {
    private val player = ExoPlayer.Builder(context).build().apply {
        setPauseAtEndOfMediaItems(false)   // 句子之间不插入暂停，衔接更紧
        setHandleAudioBecomingNoisy(true)  // 拔耳机自动停
    }

    val isPlaying: Boolean get() = player.isPlaying

    /** 追加一段音频到播放队列尾部（播放中也能追加） */
    fun enqueue(file: File) {
        player.addMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        if (!player.isPlaying) {
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun stop() {
        player.stop()
        player.clearMediaItems()
    }

    fun setSpeed(v: Float) { player.setPlaybackSpeed(v) }

    fun release() = player.release()
}
```

### 6.4 语音管道（把三者串起来）

引擎由工厂按配置创建，流水线不关心是哪一家：

```kotlin
package com.mindisle.app.audio

/** 把 TtsConfig + 解密后的 Key 解析成可直接用的引擎 */
data class ResolvedTts(
    val engine: TtsEngine,
    val voice: String,
    val speed: Float,
    val cacheKeyPrefix: String,   // 用于缓存命名，区分引擎/音色/语速
    val cacheEnabled: Boolean,
)

class SpeechPipeline(
    private val scope: CoroutineScope,
    private val player: TtsPlayer,
    private val cfgProvider: () -> ResolvedTts,   // 每次读最新配置
    private val cacheDir: File,
    private val onSentenceStart: (String) -> Unit = {},
    private val onCharsUsed: (Int) -> Unit = {},  // 累加用量，用于额度预警
    private val onError: (String) -> Unit = {},
) {
    private val splitter = SentenceSplitter()
    private val queue = Channel<String>(Channel.UNLIMITED)
    private var worker: Job? = null

    fun start() {
        splitter.reset()
        worker = scope.launch {
            for (sentence in queue) {          // 串行消费，天然限流
                val cfg = cfgProvider()
                val file = cacheFile(cfg, sentence)
                if (!file.exists()) {
                    cfg.engine.synthesize(sentence, cfg.voice, cfg.speed)
                        .onSuccess { bytes ->
                            file.parentFile?.mkdirs()
                            file.writeBytes(bytes)
                            onCharsUsed(sentence.length)
                        }
                        .onFailure {
                            onError("语音合成失败：${it.message}")
                            continue           // 跳过这句，不让整条链卡死
                        }
                }
                onSentenceStart(sentence)
                player.enqueue(file)
            }
        }
    }

    /** 接到 StreamEvent.Delta 就喂进来 */
    fun feed(delta: String) {
        splitter.feed(delta).forEach { queue.trySend(it) }
    }

    /** 流式结束 */
    fun finish() {
        splitter.flush().forEach { queue.trySend(it) }
        queue.close()
    }

    /** 打断：立刻停播 + 丢弃排队中与生成中的句子 */
    fun cancel() {
        queue.close()
        worker?.cancel()
        player.stop()
    }

    private fun cacheFile(cfg: ResolvedTts, text: String): File {
        if (!cfg.cacheEnabled) return File.createTempFile("tts", ".mp3", cacheDir)
        // 用 SHA-256 前 16 位，避免 String.hashCode 碰撞导致念错内容
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${cfg.cacheKeyPrefix}|$text".toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$digest.mp3")
    }
}
```

### 6.5 接进 ChatViewModel（改动极小）

现有 `startStream` 的 Delta 分支加一行即可：

```kotlin
repo.stream(req).collect { ev ->
    when (ev) {
        is StreamEvent.Delta -> {
            sb.append(ev.text)
            if (speech != null) speech.feed(ev.text)     // ← 唯一新增
            // ...原有 40ms 节流逻辑不变
        }
        // ...
    }
}
```

流结束时 `speech?.finish()`，`stop()` 里 `speech?.cancel()`，`onCleared()` 里 `player.release()`。

**关键**：`regenerate()` 和 `stop()` 必须先 `cancel()`，否则旧语音还在播、新语音已经开始，会重叠。

---

## 七、UI 改动

1. **消息气泡**：`MessageBubble` 的 `MetricAction` 行（已有 复制/重新生成/删除）加一个喇叭图标；播放中变成停止图标。已有 `actionsExpanded` 折叠逻辑，不用新做组件。
2. **设置页**：新增"语音朗读"分区（`SettingsScreen` 已有 `SectionLabel` + `SurfaceCard` + `SettingRow`，直接复用）：
   - 总开关 / 自动朗读 / 长回复不自动播阈值
   - 服务商（复用现有 Provider 下拉，或自定义）
   - 音色试听、语速 0.7–1.5
   - 缓存占用与清空
3. **角色编辑页**：加"音色"选择器。
4. **播放态指示**：顶栏或气泡上一条细微波形动画（可用现有 `TypingDots` 改）。

---

## 八、必须处理的问题

| 问题 | 处理 |
|---|---|
| **额度/费用失控** | 自动朗读默认只在 ≤600 字时触发；设置页显示本月已用字符数与剩余额度；到 80% 时提示 |
| **打断/重叠** | `stop()` / `regenerate()` / 发送新消息 → 一律先 `cancel()` |
| **429 / 1 并发限制** | Azure F0 只有 1 并发，串行队列天然合规；失败句子跳过并降级到系统 TTS |
| **多音字、数字读错** | Azure 走 SSML，可用 `<phoneme>` 精确指定拼音、`<break>` 控制停顿；Google 用 SSML 同理；OpenAI 用 `instructions` |
| **音频焦点** | ExoPlayer `setHandleAudioBecomingNoisy(true)`；来电由系统自动暂停 |
| **后台播放**（Android 14） | 若要锁屏继续播，需 `MediaSessionService` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 权限与 service 类型声明。**MVP 不做**，App 退到后台就暂停 |
| **缓存膨胀** | `cacheDir/tts` 按 LRU 清理，上限 200MB，设置页可一键清空 |
| **隐私措辞** | README 的"数据全部本地存储"需改为"对话存本地，朗读时文本会发送至你配置的语音服务商" |
| **Manifest** | 新增 `android.permission.POST_NOTIFICATIONS`（若要通知栏控制）；后台播放再加前台服务权限。**不需要** `RECORD_AUDIO` |
| **系统 TTS 兜底差异** | `SystemTtsEngine` 直接调 `synthesizeToFile` 再交给 ExoPlayer 播，链路与云端一致；不同机型音质差异大，仅作兜底 |

---

## 九、分阶段落地

| 阶段 | 内容 | 工作量 | 交付价值 |
|---|---|---|---|
| **P0 打通** | `TtsConfig` + `AzureTtsEngine`（免费额度先用）+ media3 + 气泡喇叭按钮，整段合成后播放 | 0.5–1 天 | 立刻能听，零成本验证音色 |
| **P1 流式** | `SentenceSplitter` + `SpeechPipeline` + 自动朗读 + 打断 | 1 天 | **核心体验达成**：边生成边说话 |
| **P2 打磨** | 缓存、系统 TTS 兜底、Google 引擎、角色音色、语速、用量统计、设置页 | 1 天 | 可日常使用 |
| **P3 进阶**（可选） | 后台播放通知栏、句子级高亮跟读、ASR 语音输入 → 全双工对话 | 2–3 天 | 真正的语音陪伴 |

**建议先做 P0+P1**，两天内就能听到效果，再决定要不要投入 P3。

---

## 十、风险提示

1. **优先用免费额度，别一上来就付费**。Azure F0 每月 50 万字符，对个人用量（约 27 万字/月）基本够；不够再切 Google（400 万字/月），两家都免费。
2. **Edge TTS 别当主力**。它是非官方接口，2026-10-13 因微软加强 `Sec-MS-GEC` 校验全线 403，虽然 7.3.1 已修复，但这类事故会重复发生。要用就用 Azure 官方 API，音色完全一样。
3. **端侧 Kokoro 在手机上慢于实时**（低端机合成 1 分钟音频要 2–3 分钟），对话场景不可用；真要离线选 Piper。
4. **中文自然度不要只看 demo**。上线前用你自己的真实对话语料测：多音字、金额日期、中英混排、长句停顿。
5. **流式切分质量直接决定听感**。切太碎（每 5 字一段）会有明显接缝和换气感；切太长则首字延迟回到 1 秒以上。`minLen=6 / softMax=40 / hardMax=120` 是经验起点，需要按实际音色微调。
6. **不要一开始就做全双工**。语音输入 + 打断 + 回声消除是另一个量级的工作量，先把"朗读"做扎实。
7. **引擎数量控制在 3 个以内**（Azure / Google / OpenAI 兼容）。阿里云、火山、腾讯的原生 TTS 是私有 WebSocket 协议，每家一套握手和鉴权，接三家会被拖死。
