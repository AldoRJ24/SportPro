package com.sportpro.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.Metadata
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.container.Mp4LocationData
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.sportpro.app.R
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.AppMessageException
import com.sportpro.app.core.data.MAX_MEDIA_BYTES
import com.sportpro.app.core.data.VideoStep
import com.sportpro.app.core.data.planVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Foto o video ya listo para subir (archivo temporal y su miniatura). */
class PreparedMedia(
    val file: File,
    val thumb: File,
    val video: Boolean,
    val width: Int,
    val height: Int,
    val durationMs: Int? = null,
)

/** true si lo elegido es un video. */
fun isVideo(context: Context, uri: Uri): Boolean = context.contentResolver.getType(uri)?.startsWith("video/") == true

private fun workDir(context: Context, folder: String) = File(context.cacheDir, folder).apply { mkdirs() }

/** Borra los archivos temporales de la publicación. */
fun clearUploadDir(context: Context) {
    File(context.cacheDir, "post-upload").deleteRecursively()
}

/**
 * Foto: se reduce a 1440 px y se vuelve a comprimir en JPEG. Al volver a crearla se pierden los datos
 * ocultos del original (ubicación GPS, modelo del celular…), que no deben publicarse.
 */
suspend fun preparePhoto(context: Context, uri: Uri, name: String, folder: String = "post-upload"): PreparedMedia = withContext(Dispatchers.IO) {
    val bitmap = try {
        decodeScaled(context, uri, 1440)
    } catch (e: Exception) {
        throw AppMessageException(AppText.get(R.string.post_media_unreadable))
    }
    val file = File(workDir(context, folder), "$name.jpg")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 84, it) }
    val thumb = File(workDir(context, folder), "$name-thumb.jpg")
    writeThumb(bitmap, thumb)
    PreparedMedia(file, thumb, video = false, width = bitmap.width, height = bitmap.height)
}

private fun decodeScaled(context: Context, uri: Uri, maxSide: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val scale = maxSide.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1f) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

private fun writeThumb(source: Bitmap, to: File, side: Int = 480) {
    val scale = side.toFloat() / minOf(source.width, source.height)
    val small = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true) else source
    to.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 78, it) }
}

private class VideoInfo(val width: Int, val height: Int, val durationMs: Long, val hasAudio: Boolean, val hdr: Boolean) {
    val shortSide: Int get() = minOf(width, height)
}

/** Brillos HDR (PQ y HLG) de MediaFormat: en un celular sin HDR se verían lavados. */
private val HDR_TRANSFERS = setOf(6, 7)

private fun readInfo(setSource: (MediaMetadataRetriever) -> Unit): VideoInfo {
    val r = MediaMetadataRetriever()
    try {
        setSource(r)
        fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
        val w = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val h = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        val turned = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0
        return VideoInfo(
            if (turned) h else w, if (turned) w else h, num(MediaMetadataRetriever.METADATA_KEY_DURATION),
            hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null,
            hdr = android.os.Build.VERSION.SDK_INT >= 30 && num(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER).toInt() in HDR_TRANSFERS,
        )
    } finally {
        r.release()
    }
}

private fun sizeOf(context: Context, uri: Uri): Long =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
    } ?: runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: 0L

/**
 * Video: si pesa poco se deja con su calidad; si pesa mucho se baja a 720p, 480p o 360p, lo primero
 * que entre en [MAX_MEDIA_BYTES]. Si ni a 360p entra, se avisa enseguida (sin comprimir en vano).
 * Siempre se vuelve a empaquetar como MP4 (H.264 + AAC) y sin ubicación GPS.
 */
suspend fun prepareVideo(context: Context, uri: Uri, name: String, folder: String = "post-upload", onProgress: (Float) -> Unit): PreparedMedia {
    val (info, size) = withContext(Dispatchers.IO) {
        try {
            readInfo { it.setDataSource(context, uri) } to sizeOf(context, uri)
        } catch (e: Exception) {
            throw AppMessageException(AppText.get(R.string.post_media_unreadable))
        }
    }
    if (info.durationMs <= 0 || info.shortSide <= 0) throw AppMessageException(AppText.get(R.string.post_media_unreadable))
    val steps = planVideo(size, info.durationMs, info.shortSide)
    val out = File(withContext(Dispatchers.IO) { workDir(context, folder) }, "$name.mp4")
    var failure: Exception? = null
    for (step in steps) {
        try {
            onProgress(0f)
            exportVideo(context, uri, info, step, out, onProgress)
            if (out.length() in 1..MAX_MEDIA_BYTES) {
                return withContext(Dispatchers.IO) {
                    val result = readInfo { it.setDataSource(out.path) }
                    val thumb = File(workDir(context, folder), "$name-thumb.jpg")
                    val frame = MediaMetadataRetriever().run {
                        try {
                            setDataSource(out.path)
                            getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        } finally {
                            release()
                        }
                    } ?: throw AppMessageException(AppText.get(R.string.post_media_unreadable))
                    writeThumb(frame, thumb, 720)
                    PreparedMedia(out, thumb, video = true, width = result.width, height = result.height, durationMs = result.durationMs.toInt())
                }
            }
            failure = null   // se comprimió bien pero sigue pesado: se prueba con menos calidad
        } catch (e: CancellationException) {
            throw e
        } catch (e: ExportException) {
            failure = e      // este celular no pudo con esa calidad: se prueba con la siguiente
        }
    }
    throw AppMessageException(
        if (failure != null) AppText.get(R.string.post_video_failed) else AppText.get(R.string.post_video_too_heavy, (MAX_MEDIA_BYTES / 1024 / 1024).toInt()),
    )
}

/** Una pasada de compresión con Media3. Se puede cancelar (al salir de la pantalla). */
@OptIn(UnstableApi::class)
private suspend fun exportVideo(context: Context, uri: Uri, info: VideoInfo, step: VideoStep, out: File, onProgress: (Float) -> Unit) =
    withContext(Dispatchers.Main) {
        coroutineScope {
            val effects: List<Effect> = step.height?.let { listOf(Presentation.createForShortSide(it)) }.orEmpty()
            val item = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setEffects(Effects(emptyList<AudioProcessor>(), effects)).build()
            val builder = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                // Sin ubicación: el GPS que graban los celulares no se publica
                .setMuxerFactory(InAppMp4Muxer.Factory { entries: MutableSet<Metadata.Entry> -> entries.removeAll { it is Mp4LocationData } })
            step.videoBitrate?.let {
                builder.setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(it).build())
                        .build(),
                )
            }
            val transformer = builder.build()
            val sequence = if (info.hasAudio) EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item)) else EditedMediaItemSequence.withVideoFrom(listOf(item))
            val composition = Composition.Builder(sequence).apply {
                // Solo si hace falta: pedirlo obliga a recomprimir hasta los videos livianos
                if (info.hdr) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            }.build()
            val ticker = launch {
                val holder = ProgressHolder()
                while (isActive) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    delay(150)
                }
            }
            try {
                suspendCancellableCoroutine { cont ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    out.delete()
                    transformer.start(composition, out.path)
                    cont.invokeOnCancellation { runCatching { transformer.cancel() } }
                }
            } finally {
                ticker.cancel()
            }
        }
    }
