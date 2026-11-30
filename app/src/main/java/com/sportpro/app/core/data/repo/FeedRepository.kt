package com.sportpro.app.core.data.repo

import com.sportpro.app.core.data.StoryViewer
import com.sportpro.app.core.data.Story
import com.sportpro.app.BuildConfig
import com.sportpro.app.core.data.CommentResult
import com.sportpro.app.core.data.CommentStatus
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.LikeResult
import com.sportpro.app.core.data.PostAudience
import com.sportpro.app.core.data.PostComment
import com.sportpro.app.core.data.PostMedia
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.ReportResult
import com.sportpro.app.core.data.StoryBubble
import com.sportpro.app.core.data.decodeRows
import com.sportpro.app.core.data.decodeScalar
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.UploadStatus
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours

/**
 * PUBLICACIONES DE INICIO (migraciones 006 y 031): resúmenes de partido aprobados y publicaciones
 * libres de entrenadores y administradores. Todo pasa por funciones SQL que validan quién puede
 * publicar, ver, comentar o moderar; la app no escribe en las tablas.
 */
class FeedRepository(private val client: SupabaseClient) {

    // ---------- Listas ----------

    /** Publicaciones de una lista, de la más reciente a la más antigua. [before] = sortAt de la última. */
    suspend fun posts(scope: FeedScope, before: String? = null, limit: Int = PAGE): List<FeedPost> {
        val rows: List<FeedPost> = client.postgrest.rpc("get_posts", buildJsonObject {
            put("p_scope", scope.scope)
            put("p_id", scope.id)
            put("p_before", before)
            put("p_limit", limit)
            if (scope.tag != null) put("p_tag", scope.tag)
        }).decodeRows()
        // Un solo pedido de enlaces para toda la página (si falla, cada foto pide el suyo)
        runCatching { signUrls(rows.flatMap { p -> p.media.flatMap { listOfNotNull(it.thumb, it.path) } }) }
        return rows
    }

    /** Burbujas de arriba en Inicio: a quienes sigo y mis equipos; primero los que juegan ahora. */
    suspend fun storyBar(): List<StoryBubble> = client.postgrest.rpc("story_bar").decodeRows()

    // ---------- Historias (migración 035) ----------

    suspend fun stories(kind: String, id: String): List<Story> {
        val rows: List<Story> = client.postgrest.rpc("get_stories", buildJsonObject { put("p_kind", kind); put("p_id", id) }).decodeRows()
        runCatching { signUrls(rows.flatMap { listOfNotNull(it.path, it.thumb) }) }
        return rows
    }

    /** La marca como vista y, si [liked] no es null, pone o quita el me gusta. */
    suspend fun storySeen(storyId: String, liked: Boolean? = null) {
        client.postgrest.rpc("story_seen", buildJsonObject { put("p_story", storyId); put("p_liked", liked) })
    }

    suspend fun storyViewers(storyId: String): List<StoryViewer> =
        client.postgrest.rpc("story_viewers", buildJsonObject { put("p_story", storyId) }).decodeRows()

    suspend fun deleteStory(storyId: String) {
        client.postgrest.rpc("story_delete", buildJsonObject { put("p_story", storyId) })
    }

    suspend fun reportStory(storyId: String, reason: ReportReason): ReportResult =
        client.postgrest.rpc("report_story", buildJsonObject { put("p_story", storyId); put("p_reason", reason.code) }).decodeScalar()

    suspend fun createStory(storyId: String, academyId: String, teamId: String?, audience: PostAudience, caption: String, media: PostMedia, consent: Boolean) {
        client.postgrest.rpc("story_create", buildJsonObject {
            put("p_id", storyId)
            put("p_academy", academyId)
            put("p_team", teamId)
            put("p_audience", audience.code)
            put("p_caption", caption)
            put("p_kind", media.kind)
            put("p_path", media.path)
            put("p_thumb", media.thumb)
            put("p_width", media.width)
            put("p_height", media.height)
            put("p_duration", media.durationMs)
            put("p_consent", consent)
        })
    }

    /** Borra del Storage los archivos de mis historias ya vencidas (para no llenar el espacio). */
    suspend fun purgeOldStories() {
        runCatching {
            val paths: List<String> = client.postgrest.rpc("purge_my_stories").decodeRows()
            discardMedia(paths)
        }
    }

    // ---------- Publicar ----------

    suspend fun canPublish(): Boolean = client.postgrest.rpc("can_publish_posts").decodeScalar()

    /** Sube un archivo a mi carpeta del bucket privado y devuelve su ruta. */
    suspend fun uploadMedia(postId: String, fileName: String, file: File, video: Boolean, onProgress: (Float) -> Unit): String {
        val me = checkNotNull(client.auth.currentUserOrNull()).id
        val path = "$me/$postId/$fileName"
        client.storage.from(BUCKET).uploadAsFlow(path, file) {
            contentType = if (video) ContentType.Video.MP4 else ContentType.Image.JPEG
            upsert = false
        }.collect { if (it is UploadStatus.Progress && it.contentLength > 0) onProgress(it.totalBytesSend.toFloat() / it.contentLength) }
        return path
    }

    /** Limpia archivos de una publicación que no llegó a crearse (el servidor no deja borrar los ya publicados). */
    suspend fun discardMedia(paths: List<String>) {
        if (paths.isNotEmpty()) runCatching { client.storage.from(BUCKET).delete(paths) }
    }

    suspend fun create(
        postId: String, academyId: String, teamId: String?, audience: PostAudience, body: String,
        media: List<PostMedia>, comments: Boolean, consent: Boolean,
    ) {
        client.postgrest.rpc("post_create", buildJsonObject {
            put("p_id", postId)
            put("p_academy", academyId)
            put("p_team", teamId)
            put("p_audience", audience.code)
            put("p_body", body)
            put("p_media", buildJsonArray {
                media.forEach { m ->
                    addJsonObject {
                        put("kind", m.kind)
                        put("path", m.path)
                        put("thumb", m.thumb)
                        put("width", m.width)
                        put("height", m.height)
                        put("duration_ms", m.durationMs)
                    }
                }
            })
            put("p_comments", comments)
            put("p_consent", consent)
        })
    }

    suspend fun edit(postId: String, body: String) {
        client.postgrest.rpc("post_edit", buildJsonObject { put("p_post", postId); put("p_body", body) })
    }

    /** La retira: deja de verse, pero queda como registro en el servidor. */
    suspend fun delete(postId: String) {
        client.postgrest.rpc("post_delete", buildJsonObject { put("p_post", postId) })
    }

    /** Guardar / quitar de guardados. Solo yo los veo. Devuelve si quedó guardada. */
    suspend fun toggleSave(postId: String): Boolean =
        client.postgrest.rpc("toggle_post_save", buildJsonObject { put("p_post", postId) }).decodeScalar()

    suspend fun reportPost(postId: String, reason: ReportReason): ReportResult =
        client.postgrest.rpc("report_post", buildJsonObject {
            put("p_post", postId)
            put("p_reason", reason.code)
        }).decodeScalar()

    // ---------- Archivos privados: enlaces temporales ----------

    private class Signed(val url: String, val until: Long)
    private val signed = ConcurrentHashMap<String, Signed>()

    /** Enlace temporal (1 hora) de un archivo. null si no puedo verlo. */
    suspend fun mediaUrl(path: String): String? {
        fresh(path)?.let { return it }
        runCatching { signUrls(listOf(path)) }
        return fresh(path)
    }

    private fun fresh(path: String): String? = signed[path]?.takeIf { it.until > System.currentTimeMillis() }?.url

    private suspend fun signUrls(paths: List<String>) {
        val missing = paths.distinct().filter { fresh(it) == null }
        if (missing.isEmpty()) return
        val until = System.currentTimeMillis() + 50 * 60_000L   // se renueva 10 minutos antes de vencer
        client.storage.from(BUCKET).createSignedUrls(1.hours, missing).forEach { s ->
            if (s.signedURL.isNotBlank()) {
                val url = if (s.signedURL.startsWith("http")) s.signedURL else "${BuildConfig.SUPABASE_URL}/storage/v1/${s.signedURL.trimStart('/')}"
                signed[s.path] = Signed(url, until)
            }
        }
    }

    /** Al cambiar de cuenta no quedan enlaces de la anterior. */
    fun forgetUrls() = signed.clear()

    // ---------- Me gusta y comentarios ----------

    // Me gusta / quitar me gusta. Devuelve el estado final y el total (el servidor cuenta).
    suspend fun toggleLike(postId: String): LikeResult =
        client.postgrest.rpc("toggle_post_like", buildJsonObject { put("p_match", postId) }).decodeScalar()

    // Comentarios visibles (los eliminados no se devuelven). Menores aparecen como «Nombre I.».
    suspend fun comments(postId: String): List<PostComment> =
        client.postgrest.rpc("get_post_comments", buildJsonObject { put("p_match", postId) }).decodeRows()

    // Comentar: el servidor valida longitud (1–500), anti-spam, suspensión y lenguaje ofensivo.
    // Un comentario ofensivo no es un error: vuelve con blocked = true y el strike ya registrado.
    suspend fun addComment(postId: String, body: String): CommentResult =
        client.postgrest.rpc("add_post_comment", buildJsonObject {
            put("p_match", postId)
            put("p_body", body)
        }).decodeScalar()

    // Reportar un comentario ajeno con un motivo. Con 3 reportes de personas distintas se elimina.
    suspend fun reportComment(commentId: String, reason: ReportReason): ReportResult =
        client.postgrest.rpc("report_post_comment", buildJsonObject {
            put("p_comment", commentId)
            put("p_reason", reason.code)
        }).decodeScalar()

    // Strikes de la semana y suspensión vigente (para avisar antes de que escriba)
    suspend fun myCommentStatus(): CommentStatus =
        client.postgrest.rpc("my_comment_status").decodeScalar()

    // Eliminar: mi comentario, o cualquiera si modero la publicación. Queda en la auditoría.
    suspend fun deleteComment(commentId: String) {
        client.postgrest.rpc("delete_post_comment", buildJsonObject { put("p_comment", commentId) })
    }

    // Moderación: activar o desactivar los comentarios de la publicación.
    suspend fun setCommentsEnabled(postId: String, enabled: Boolean) {
        client.postgrest.rpc("set_post_comments_enabled", buildJsonObject {
            put("p_match", postId)
            put("p_enabled", enabled)
        })
    }

    /** Tiempo real: publicaciones nuevas, me gusta y comentarios de lo que puedo ver (RLS). */
    fun observe(): Flow<Unit> = channelFlow {
        val channel = client.channel("feed-${UUID.randomUUID()}")
        val posts = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "posts" }
        val likes = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "post_likes" }
        val comments = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "post_comments" }
        launch { merge(posts, likes, comments).collect { send(Unit) } }
        channel.subscribe()
        awaitClose {
            CoroutineScope(Dispatchers.IO).launch { runCatching { client.realtime.removeChannel(channel) } }
        }
    }

    companion object {
        const val PAGE = 20
        private const val BUCKET = "post-media"
    }
}
