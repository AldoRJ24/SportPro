package com.sportpro.app.core.chat

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.sportpro.app.core.data.waveformOf
import com.sportpro.app.ui.feed.newPostPlayer
import java.io.File
import java.util.UUID

class VoiceNote(val file: File, val durationMs: Int, val waveform: List<Int>)

/** Graba una nota de voz en AAC mono (~4 KB por segundo). Máximo 5 minutos. */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private val levels = mutableListOf<Int>()

    val elapsedMs: Long get() = if (recorder == null) 0 else SystemClock.elapsedRealtime() - startedAt

    /** false si el micrófono está ocupado o no se pudo iniciar. */
    fun start(): Boolean {
        cancel()
        val out = File(File(context.cacheDir, "voice-notes").apply { mkdirs() }, UUID.randomUUID().toString() + ".m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(48_000)
            r.setMaxDuration(MAX_MS)
            r.setOutputFile(out)
            r.prepare()
            r.start()
            recorder = r
            file = out
            startedAt = SystemClock.elapsedRealtime()
            levels.clear()
            true
        } catch (e: Exception) {
            runCatching { r.release() }
            out.delete()
            false
        }
    }

    /** Nivel de ahora (0..1); se llama varias veces por segundo mientras graba. */
    fun sample(): Float {
        val level = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        levels += level
        return (level / 16_000f).coerceIn(0f, 1f)
    }

    /** null si fue demasiado corta o falló: no se envía. */
    fun stop(): VoiceNote? {
        val r = recorder ?: return null
        val duration = elapsedMs
        val out = file
        recorder = null
        file = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok || out == null || duration < MIN_MS) {
            out?.delete()
            return null
        }
        return VoiceNote(out, duration.toInt(), waveformOf(levels.toList()))
    }

    fun cancel() {
        recorder?.let { r -> runCatching { r.stop() }; r.release() }
        recorder = null
        file?.delete()
        file = null
    }

    companion object {
        const val MIN_MS = 700L
        const val MAX_MS = 5 * 60_000
    }
}

/** Reproductor de notas de voz del chat: suena una a la vez. */
@Stable
class VoicePlayer(context: Context) {
    private val player: ExoPlayer = newPostPlayer(context)
    var currentId by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    val progress = mutableFloatStateOf(0f)

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) stop()
            }

            override fun onPlayerError(error: PlaybackException) = stop()
        })
    }

    /** Toca: pausa o sigue. [url] solo se pide si es otra nota. */
    suspend fun toggle(id: String, path: String, url: suspend (String) -> String?) {
        if (currentId == id) {
            player.playWhenReady = !player.playWhenReady
            return
        }
        val link = url(path) ?: return
        currentId = id
        progress.floatValue = 0f
        player.setMediaItem(MediaItem.Builder().setUri(link).setCustomCacheKey(path).build())
        player.prepare()
        player.playWhenReady = true
    }

    fun seek(id: String, part: Float) {
        if (currentId == id && player.duration > 0) {
            player.seekTo((player.duration * part.coerceIn(0f, 1f)).toLong())
            tick()
        }
    }

    fun tick() {
        val total = player.duration
        if (currentId != null && total > 0) progress.floatValue = (player.currentPosition.toFloat() / total).coerceIn(0f, 1f)
    }

    fun stop() {
        player.stop()
        currentId = null
        playing = false
        progress.floatValue = 0f
    }

    fun release() = player.release()
}
