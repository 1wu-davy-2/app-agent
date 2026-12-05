package com.mindisle.app.audio

/**
 * Edge / Azure 中文音色清单。
 *
 * 可用范围是微软侧的白名单，实测于 2026-12：普通话音色共 7 个可用，
 * 另有 6 个方言/港台音色。部分 Azure 文档里的音色（晓辰、晓涵、云枫等）
 * Edge 接口不开放，请勿加入此表。
 *
 * [rawName] 为 res/raw 下的试听文件名（已去掉扩展名），用于设置页试听。
 * 若该资源缺失，试听会退化为提示音，不影响正式朗读。
 */
data class VoiceSpec(
    val id: String,
    /** 完整 voice 名，Edge 与 Azure 通用 */
    val voiceName: String,
    val label: String,
    val gender: String,
    val style: String,
    val rawName: String,
)

object Voices {

    /** 默认音色：云希（阳光少年） */
    const val DEFAULT_ID = "zh-CN-YunxiNeural"

    val all: List<VoiceSpec> = listOf(
        VoiceSpec(
            id = "zh-CN-XiaoxiaoNeural",
            voiceName = "zh-CN-XiaoxiaoNeural",
            label = "晓晓",
            gender = "女",
            style = "温暖亲和 · 最百搭",
            rawName = "voice_01_xiaoxiao",
        ),
        VoiceSpec(
            id = "zh-CN-XiaoyiNeural",
            voiceName = "zh-CN-XiaoyiNeural",
            label = "晓伊",
            gender = "女",
            style = "活泼年轻",
            rawName = "voice_02_xiaoyi",
        ),
        VoiceSpec(
            id = "zh-CN-XiaoxuanNeural",
            voiceName = "zh-CN-XiaoxuanNeural",
            label = "晓萱",
            gender = "女",
            style = "成熟沉稳 · 御姐",
            rawName = "voice_03_xiaoxuan",
        ),
        VoiceSpec(
            id = "zh-CN-YunxiNeural",
            voiceName = "zh-CN-YunxiNeural",
            label = "云希",
            gender = "男",
            style = "阳光少年 · 默认",
            rawName = "voice_04_yunxi",
        ),
        VoiceSpec(
            id = "zh-CN-YunjianNeural",
            voiceName = "zh-CN-YunjianNeural",
            label = "云健",
            gender = "男",
            style = "浑厚有力 · 解说",
            rawName = "voice_05_yunjian",
        ),
        VoiceSpec(
            id = "zh-CN-YunxiaNeural",
            voiceName = "zh-CN-YunxiaNeural",
            label = "云夏",
            gender = "男",
            style = "软萌少年",
            rawName = "voice_06_yunxia",
        ),
        VoiceSpec(
            id = "zh-CN-YunyangNeural",
            voiceName = "zh-CN-YunyangNeural",
            label = "云扬",
            gender = "男",
            style = "专业可靠 · 播报",
            rawName = "voice_07_yunyang",
        ),
        VoiceSpec(
            id = "zh-CN-liaoning-XiaobeiNeural",
            voiceName = "zh-CN-liaoning-XiaobeiNeural",
            label = "晓北",
            gender = "女",
            style = "东北话 · 幽默",
            rawName = "voice_08_xiaobei",
        ),
        VoiceSpec(
            id = "zh-CN-shaanxi-XiaoniNeural",
            voiceName = "zh-CN-shaanxi-XiaoniNeural",
            label = "晓妮",
            gender = "女",
            style = "陕西话 · 明亮",
            rawName = "voice_09_xiaoni",
        ),
        VoiceSpec(
            id = "zh-HK-HiuMaanNeural",
            voiceName = "zh-HK-HiuMaanNeural",
            label = "曉曼",
            gender = "女",
            style = "粤语",
            rawName = "voice_10_hiumaan",
        ),
        VoiceSpec(
            id = "zh-HK-WanLungNeural",
            voiceName = "zh-HK-WanLungNeural",
            label = "雲龍",
            gender = "男",
            style = "粤语",
            rawName = "voice_11_wanlung",
        ),
        VoiceSpec(
            id = "zh-TW-HsiaoChenNeural",
            voiceName = "zh-TW-HsiaoChenNeural",
            label = "曉臻",
            gender = "女",
            style = "台湾国语",
            rawName = "voice_12_hsiaochen",
        ),
        VoiceSpec(
            id = "zh-TW-YunJheNeural",
            voiceName = "zh-TW-YunJheNeural",
            label = "雲哲",
            gender = "男",
            style = "台湾国语",
            rawName = "voice_13_yunjhe",
        ),
    )

    fun byId(id: String): VoiceSpec =
        all.firstOrNull { it.id == id }
            ?: all.first { it.id == DEFAULT_ID }
}
