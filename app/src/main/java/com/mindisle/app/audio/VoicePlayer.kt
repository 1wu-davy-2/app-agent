package com.mindisle.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/**
 * 语音播放器。
 *
 * 用 MediaPlayer 而不是 ExoPlayer：本项目只播 mp3、不需要播放列表与后台服务，
 * 引 media3 会多 1.5MB 依赖。这里只需要"放一个文件、放完回调、随时能停"。
 *
 * 串行播放：同一时刻只播一个片段，由 [SpeechManager] 保证顺序。
 */
class VoicePlayer(private val context: Context) {

    private var mp3: MediaPlayer? = null
    private var current: suspend (Boolean) -> Unit = {}

    /** 播放一个 mp3 文件，挂起直到播放结束；返回是否正常播完 */
    suspend fun play(file: File): Boolean = suspendCancellableCoroutine { cont ->
        stopInternal()
        val player = MediaPlayer()
        mp3 = player
        var resumed = false

        fun finish(ok: Boolean) {
            if (resumed) return
            resumed = true
            runCatching { player.release() }
            if (mp3 === player) mp3 = null
            if (cont.isActive) cont.resume(ok)
        }

        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(context, Uri.fromFile(file))
            player.setOnCompletionListener { finish(true) }
            player.setOnErrorListener { _, _, _ -> finish(false); true }
            player.prepare()
            player.start()
        }.onFailure {
            finish(false)
        }

        cont.invokeOnCancellation {
            runCatching { player.stop() }
            runCatching { player.release() }
            if (mp3 === player) mp3 = null
        }
    }

    /** 播放 res/raw 下的试听资源 */
    suspend fun playRaw(resId: Int): Boolean = suspendCancellableCoroutine { cont ->
        stopInternal()
        val player = MediaPlayer()
        mp3 = player
        var resumed = false

        fun finish(ok: Boolean) {
            if (resumed) return
            resumed = true
            runCatching { player.release() }
            if (mp3 === player) mp3 = null
            if (cont.isActive) cont.resume(ok)
        }

        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            context.resources.openRawResourceFd(resId).use { afd ->
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            player.setOnCompletionListener { finish(true) }
            player.setOnErrorListener { _, _, _ -> finish(false); true }
            player.prepare()
            player.start()
        }.onFailure {
            finish(false)
        }

        cont.invokeOnCancellation {
            runCatching { player.stop() }
            runCatching { player.release() }
            if (mp3 === player) mp3 = null
        }
    }

    fun stop() {
        stopInternal()
    }

    private fun stopInternal() {
        mp3?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        mp3 = null
    }

    val isPlaying: Boolean
        get() = runCatching { mp3?.isPlaying == true }.getOrDefault(false)
}
