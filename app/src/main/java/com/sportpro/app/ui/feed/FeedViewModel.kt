package com.sportpro.app.ui.feed
import com.sportpro.app.R
import com.sportpro.app.core.AppText

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.PostComment
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.formatDayTime
import com.sportpro.app.core.data.friendlyMessage
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedUi(
    val loading: Boolean = true,
    val posts: List<FeedPost> = emptyList(),
    val error: String? = null,
    /** Publicación con la hoja de comentarios abierta (null = cerrada). */
    val openMatchId: String? = null,
    val comments: List<PostComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val sending: Boolean = false,
    /** Hasta cuándo no puedo comentar (3 comentarios eliminados en una semana). null = puedo. */
    val bannedUntil: String? = null,
) {
    val openPost: FeedPost? get() = posts.firstOrNull { it.matchId == openMatchId }
}

/**
 * Feed de Inicio estilo Instagram: publicaciones (resúmenes IA aprobados), me gusta y comentarios.
 * - Escucha Realtime: si alguien da like o comenta, se recarga (debounce para agrupar ráfagas).
 * - El like es «optimista»: se pinta al instante y luego se corrige con la respuesta del servidor.
 * - La moderación (eliminar comentarios, desactivarlos) la valida el servidor: aquí solo se llama.
 */
@OptIn(FlowPreview::class)
class FeedViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(FeedUi())
    val ui: StateFlow<FeedUi> = _ui.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        load()
        viewModelScope.launch {
            container.feed.observe().debounce(400).catch { }.collect {
                load()
                _ui.value.openMatchId?.let { loadComments(it) }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            try {
                val posts = container.feed.feed()
                _ui.update { it.copy(loading = false, posts = posts, error = null) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    fun toggleLike(post: FeedPost) {
        updatePost(post.matchId) {
            it.copy(liked = !it.liked, likes = (it.likes + (if (it.liked) -1 else 1)).coerceAtLeast(0))
        }
        viewModelScope.launch {
            try {
                val r = container.feed.toggleLike(post.matchId)
                updatePost(post.matchId) { it.copy(liked = r.liked, likes = r.likes) }
            } catch (e: Exception) {
                updatePost(post.matchId) { it.copy(liked = post.liked, likes = post.likes) }
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun openComments(post: FeedPost) {
        _ui.update { it.copy(openMatchId = post.matchId, comments = emptyList(), commentsLoading = true) }
        loadComments(post.matchId)
        // Si estoy suspendido, la caja de texto lo dice antes de que escriba
        viewModelScope.launch {
            runCatching { container.feed.myCommentStatus() }.onSuccess { s -> _ui.update { it.copy(bannedUntil = s.bannedUntil) } }
        }
    }

    fun closeComments() {
        _ui.update { it.copy(openMatchId = null, comments = emptyList()) }
    }

    private fun loadComments(matchId: String) {
        viewModelScope.launch {
            try {
                val list = container.feed.comments(matchId)
                if (_ui.value.openMatchId == matchId) _ui.update { it.copy(comments = list, commentsLoading = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(commentsLoading = false) }
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    // Publicar comentario; onSent limpia la caja de texto solo si el servidor lo aceptó.
    fun send(text: String, onSent: () -> Unit) {
        val matchId = _ui.value.openMatchId ?: return
        val body = text.trim()
        if (body.isEmpty()) return
        viewModelScope.launch {
            _ui.update { it.copy(sending = true) }
            try {
                val r = container.feed.addComment(matchId, body)
                onSent()
                if (r.blocked) {
                    // No se publicó: lenguaje ofensivo. Se informa el strike (y la suspensión si llegó a 3)
                    _ui.update { it.copy(bannedUntil = r.bannedUntil) }
                    _messages.tryEmit(
                        if (r.bannedUntil != null) AppText.get(R.string.comment_blocked_banned, formatDayTime(r.bannedUntil))
                        else AppText.get(R.string.comment_blocked, (r.strikes ?: 1).coerceAtMost(3)),
                    )
                } else {
                    updatePost(matchId) { it.copy(comments = it.comments + 1) }
                    loadComments(matchId)
                }
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            } finally {
                _ui.update { it.copy(sending = false) }
            }
        }
    }

    /** Me gusta en un comentario: se pinta al instante y se corrige con la respuesta del servidor. */
    fun toggleCommentLike(comment: PostComment) {
        fun set(liked: Boolean, likes: Int) = _ui.update { s ->
            s.copy(comments = s.comments.map { if (it.id == comment.id) it.copy(liked = liked, likes = likes) else it })
        }
        set(!comment.liked, (comment.likes + if (comment.liked) -1 else 1).coerceAtLeast(0))
        viewModelScope.launch {
            try {
                val r = container.players.toggleCommentLike(comment.id)
                set(r.liked, r.likes)
            } catch (e: Exception) {
                set(comment.liked, comment.likes)
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    /** Reporta un comentario ajeno. Si con este llega a 3 reportes, el servidor lo elimina. */
    fun report(comment: PostComment, reason: ReportReason) {
        val matchId = _ui.value.openMatchId ?: return
        viewModelScope.launch {
            try {
                val r = container.feed.reportComment(comment.id, reason)
                if (r.removed) {
                    _ui.update { s -> s.copy(comments = s.comments.filterNot { it.id == comment.id }) }
                    updatePost(matchId) { it.copy(comments = (it.comments - 1).coerceAtLeast(0)) }
                    _messages.tryEmit(AppText.get(R.string.comment_report_removed))
                } else {
                    _ui.update { s -> s.copy(comments = s.comments.map { if (it.id == comment.id) it.copy(reportedByMe = true) else it }) }
                    _messages.tryEmit(AppText.get(R.string.comment_report_sent))
                }
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    // Eliminar (mío, o de otros si modero). El servidor vuelve a verificar el permiso.
    fun delete(comment: PostComment) {
        val matchId = _ui.value.openMatchId ?: return
        viewModelScope.launch {
            try {
                container.feed.deleteComment(comment.id)
                _ui.update { s -> s.copy(comments = s.comments.filterNot { it.id == comment.id }) }
                updatePost(matchId) { it.copy(comments = (it.comments - 1).coerceAtLeast(0)) }
                _messages.tryEmit(AppText.get(R.string.feed_comentario_eliminado))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun setCommentsEnabled(post: FeedPost, enabled: Boolean) {
        viewModelScope.launch {
            try {
                container.feed.setCommentsEnabled(post.matchId, enabled)
                updatePost(post.matchId) { it.copy(commentsEnabled = enabled) }
                _messages.tryEmit(if (enabled) AppText.get(R.string.feed_comentarios_activados) else AppText.get(R.string.feed_comentarios_desactivados))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    private fun updatePost(matchId: String, f: (FeedPost) -> FeedPost) {
        _ui.update { s -> s.copy(posts = s.posts.map { if (it.matchId == matchId) f(it) else it }) }
    }
}
