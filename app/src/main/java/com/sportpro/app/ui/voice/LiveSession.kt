package com.sportpro.app.ui.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import com.sportpro.app.core.data.LiveEvent
import com.sportpro.app.core.data.LiveProtocol
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Conexión con Gemini Live. La voz viaja directo entre el celular y Google con un permiso temporal
 * de un solo uso; lo que llega se entrega ya traducido en [events].
 */
class LiveSession(token: String, private val model: String) {
    val events = Channel<LiveEvent>(Channel.UNLIMITED)

    @Volatile private var closed = false
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)      // conversación abierta: puede haber silencios largos
        .pingInterval(15, TimeUnit.SECONDS)    // detecta pronto que se cayó la red
        .build()
    private val socket: WebSocket = http.newWebSocket(
        Request.Builder().url(LiveProtocol.url(token)).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(LiveProtocol.setup(model))
            }
            // El servicio manda el JSON como texto o como binario
            override fun onMessage(webSocket: WebSocket, text: String) = deliver(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = deliver(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                end("$code $reason")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(t.message ?: "red")
        },
    )

    private fun deliver(raw: String) = LiveProtocol.parse(raw).forEach { events.trySend(it) }

    private fun end(reason: String) {
        if (closed) return
        closed = true
        events.trySend(LiveEvent.Closed(reason))
    }

    fun send(message: String) {
        if (!closed) socket.send(message)
    }

    fun close() {
        closed = true
        socket.close(1000, null)
        http.dispatcher.executorService.shutdown()
        events.close()
    }
}

/**
 * Micrófono y altavoz de la conversación en vivo.
 *  - Graba a 16 kHz con cancelación de eco, así se puede interrumpir al asistente mientras habla.
 *    Si el celular no cancela el eco, el micrófono se calla mientras suena la voz (turnos).
 *  - Reproduce a 24 kHz desde una cola que se vacía al instante cuando la persona interrumpe.
 */
class LiveAudio(
    context: Context,
    private val onChunk: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
    /** Terminó de sonar todo lo que había en la cola. */
    private val onDrained: () -> Unit,
) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes()).build()
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private val queue = LinkedBlockingQueue<ByteArray>()
    private var previousMode = AudioManager.MODE_NORMAL

    @Volatile private var running = false
    @Volatile private var written = 0L      // muestras entregadas al altavoz desde el último vaciado
    @Volatile var muted = false

    /** ¿Está sonando la voz del asistente? */
    val playing: Boolean
        get() = queue.isNotEmpty() || (track?.let { (it.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < written } ?: false)

    private fun attributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Abre micrófono y altavoz. false = el celular no lo permitió (se usa el modo normal). */
    @SuppressLint("MissingPermission") // la pantalla solo llega aquí con el permiso concedido
    fun start(): Boolean = try {
        previousMode = manager.mode
        manager.requestAudioFocus(focus)
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        useSpeaker(true)

        val inMin = AudioRecord.getMinBufferSize(IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, IN_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(inMin, CHUNK_BYTES * 4),
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "micrófono" }
        record = rec
        if (AcousticEchoCanceler.isAvailable()) echo = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
        if (NoiseSuppressor.isAvailable()) noise = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }

        val outMin = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val out = AudioTrack.Builder()
            .setAudioAttributes(attributes())
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(OUT_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setBufferSizeInBytes(maxOf(outMin, OUT_RATE / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(out.state == AudioTrack.STATE_INITIALIZED) { "altavoz" }
        track = out
        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "grabación" }
        out.play()
        running = true
        Thread({ captureLoop(rec) }, "live-mic").start()
        Thread({ playLoop(out) }, "live-speaker").start()
        true
    } catch (_: Exception) {
        release()
        false
    }

    /** Altavoz del celular, salvo que haya audífonos (con cable o Bluetooth): ahí se respetan. */
    private fun useSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!on) {
                manager.clearCommunicationDevice()
                return
            }
            val devices = manager.availableCommunicationDevices
            PREFERRED.firstNotNullOfOrNull { type -> devices.firstOrNull { it.type == type } }
                ?.let { manager.setCommunicationDevice(it) }
        } else {
            val headset = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            @Suppress("DEPRECATION")
            manager.isSpeakerphoneOn = on && !headset
        }
    }

    private fun captureLoop(rec: AudioRecord) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val buffer = ByteArray(CHUNK_BYTES)
        while (running) {
            val n = runCatching { rec.read(buffer, 0, buffer.size) }.getOrDefault(-1)
            if (n <= 0) {
                if (running) Thread.sleep(10)
                continue
            }
            // Sin cancelación de eco, el asistente se oiría a sí mismo: se escucha por turnos
            if (muted || (echo == null && playing)) {
                onLevel(0f)
                continue
            }
            onLevel(level(buffer, n))
            onChunk(Base64.encodeToString(buffer, 0, n, Base64.NO_WRAP))
        }
    }

    private fun playLoop(out: AudioTrack) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        var sounding = false
        while (running) {
            val chunk = queue.poll(60, TimeUnit.MILLISECONDS)
            if (chunk != null) {
                sounding = true
                val n = runCatching { out.write(chunk, 0, chunk.size) }.getOrDefault(-1)
                if (n > 0) written += n / 2
            } else if (sounding && !playing) {
                sounding = false
                onDrained()
            }
        }
    }

    fun play(base64: String) {
        if (running) queue.offer(Base64.decode(base64, Base64.DEFAULT))
    }

    /** Calla al asistente al instante (la persona habló encima). */
    fun flush() {
        queue.clear()
        runCatching {
            track?.pause()
            track?.flush()
            written = 0
            track?.play()
        }
    }

    fun release() {
        running = false
        queue.clear()
        runCatching { record?.stop() }
        runCatching { record?.release() }
        runCatching { echo?.release() }
        runCatching { noise?.release() }
        runCatching { track?.pause(); track?.flush(); track?.release() }
        record = null
        track = null
        runCatching { useSpeaker(false) }
        runCatching { manager.mode = previousMode }
        runCatching { manager.abandonAudioFocusRequest(focus) }
    }

    /** Volumen 0..1 (media cuadrática) para animar la esfera. */
    private fun level(pcm: ByteArray, n: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < n) {
            val v = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            sum += v.toDouble() * v
            i += 2
        }
        val rms = sqrt(sum / (n / 2).coerceAtLeast(1)) / 32768.0
        return (rms * 7.0).toFloat().coerceIn(0f, 1f)
    }

    private companion object {
        const val IN_RATE = 16_000
        const val OUT_RATE = 24_000
        const val CHUNK_BYTES = IN_RATE / 1000 * 40 * 2   // 40 ms de audio

        /** Por dónde suena, en orden: audífonos (cable, USB, Bluetooth) y, si no hay, el altavoz. */
        val PREFERRED = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )
    }
}
