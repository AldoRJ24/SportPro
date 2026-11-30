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
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.mergeFeed
import com.sportpro.app.core.data.repo.FeedRepository
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedUi(
    val loading: Boolean = true,
    val posts: List<FeedPost> = emptyList(),
    val error: String? = null,
    /** Quedan publicaciones más antiguas por cargar. */
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    /** Publicación con la hoja de comentarios abierta (null = cerrada). */
    val openId: String? = null,
    val comments: List<PostComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val sending: Boolean = false,
    /** Hasta cuándo no puedo comentar (3 comentarios eliminados en una semana). null = puedo. */
    val bannedUntil: String? = null,
) {
    val openPost: FeedPost? get() = posts.firstOrNull { it.id == openId }
}

/**
 * Lista de publicaciones estilo Instagram con me gusta, guardados y comentarios. La usan Inicio, los
 * perfiles, «Guardados» y la pantalla de una sola publicación ([scope]).
 * - Escucha Realtime: si alguien da like o comenta, se recarga (debounce para agrupar ráfagas).
 * - El like es «optimista»: se pinta al instante y luego se corrige con la respuesta del servidor.
 * - La moderación (eliminar comentarios, desactivarlos) la valida el servidor: aquí solo se llama.
 */
@OptIn(FlowPreview::class)
class FeedViewModel(private val container: AppContainer, initialScope: FeedScope = FeedScope.Home) : ViewModel() {
    /** Qué lista se muestra (inicio, siguiendo, perfil, guardados…). */
    var scope: FeedScope = initialScope
        private set

    private val _ui = MutableStateFlow(FeedUi())
    val ui: StateFlow<FeedUi> = _ui.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        load()
        viewModelScope.launch {
            container.feed.observe().debounce(400).catch { }.collect {
                load()
                _ui.value.openId?.let { loadComments(it) }
            }
        }
    }

    /** Recarga lo más reciente y conserva lo más antiguo que ya se había cargado. */
    fun load() {
        val wanted = scope
        viewModelScope.launch {
            try {
                val fresh = container.feed.posts(wanted)
                if (wanted != scope) return@launch   // cambió de lista mientras tanto
                _ui.update {
                    val merged = mergeFeed(fresh, it.posts, FeedRepository.PAGE)
                    it.copy(
                        loading = false, posts = merged, error = null,
                        // Si no había páginas extra, hay más solo si la primera vino completa
                        hasMore = if (merged.size > fresh.size) it.hasMore else fresh.size >= FeedRepository.PAGE,
                    )
                }
            } catch (e: Exception) {
                if (wanted == scope) _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    /** Siguiente página (al acercarse al final de la lista). */
    fun loadMore() {
        val s = _ui.value
        val before = s.posts.lastOrNull()?.sortAt
        if (!s.hasMore || s.loadingMore || before == null) return
        val wanted = scope
        _ui.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            try {
                val older = container.feed.posts(wanted, before)
                if (wanted != scope) return@launch
                _ui.update { u ->
                    val known = u.posts.map { it.id }.toSet()
                    u.copy(posts = u.posts + older.filter { it.id !in known }, hasMore = older.size >= FeedRepository.PAGE)
                }
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            } finally {
                _ui.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun show(newScope: FeedScope) {
        if (newScope == scope) return
        scope = newScope
        _ui.update { it.copy(loading = true, posts = emptyList(), hasMore = false, error = null) }
        load()
    }

    fun toggleLike(post: FeedPost) {
        updatePost(post.id) {
            it.copy(liked = !it.liked, likes = (it.likes + (if (it.liked) -1 else 1)).coerceAtLeast(0))
        }
        viewModelScope.launch {
            try {
                val r = container.feed.toggleLike(post.id)
                updatePost(post.id) { it.copy(liked = r.liked, likes = r.likes) }
            } catch (e: Exception) {
                updatePost(post.id) { it.copy(liked = post.liked, likes = post.likes) }
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    /** Guardar en privado: se pinta al instante. */
    fun toggleSave(post: FeedPost) {
        updatePost(post.id) { it.copy(saved = !post.saved) }
        viewModelScope.launch {
            try {
                val saved = container.feed.toggleSave(post.id)
                updatePost(post.id) { it.copy(saved = saved) }
                _messages.tryEmit(AppText.get(if (saved) R.string.post_saved else R.string.post_unsaved))
            } catch (e: Exception) {
                updatePost(post.id) { it.copy(saved = post.saved) }
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun editPost(post: FeedPost, text: String) {
        viewModelScope.launch {
            try {
                container.feed.edit(post.id, text.trim())
                updatePost(post.id) { it.copy(text = text.trim(), edited = true) }
                _messages.tryEmit(AppText.get(R.string.post_edited_ok))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun deletePost(post: FeedPost) {
        viewModelScope.launch {
            try {
                container.feed.delete(post.id)
                removePost(post.id)
                _messages.tryEmit(AppText.get(R.string.post_deleted_ok))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun reportPost(post: FeedPost, reason: ReportReason) {
        viewModelScope.launch {
            try {
                val r = container.feed.reportPost(post.id, reason)
                if (r.removed) removePost(post.id) else updatePost(post.id) { it.copy(canReport = false) }
                _messages.tryEmit(AppText.get(if (r.removed) R.string.post_report_removed else R.string.comment_report_sent))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    /** Bloquea a quien publicó: sus publicaciones salen de la lista. */
    fun block(post: FeedPost) {
        val author = post.authorId ?: return
        viewModelScope.launch {
            try {
                container.profiles.toggleBlock(author)
                _ui.update { s -> s.copy(posts = s.posts.filterNot { it.authorId == author && !it.isSummary }) }
                _messages.tryEmit(AppText.get(R.string.block_done))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    /** @usuario tocado: busca de quién es y abre su perfil. */
    fun openMention(username: String, onFound: (String) -> Unit) {
        viewModelScope.launch {
            val id = runCatching { container.profiles.resolveUsername(username) }.getOrNull()
            if (id != null) onFound(id) else _messages.tryEmit(AppText.get(R.string.mention_unknown, username))
        }
    }

    private fun removePost(id: String) =
        _ui.update { s -> s.copy(posts = s.posts.filterNot { it.id == id }, openId = s.openId.takeIf { it != id }) }

    fun openComments(post: FeedPost) {
        _ui.update { it.copy(openId = post.id, comments = emptyList(), commentsLoading = true) }
        loadComments(post.id)
        // Si estoy suspendido, la caja de texto lo dice antes de que escriba
        viewModelScope.launch {
            runCatching { container.feed.myCommentStatus() }.onSuccess { s -> _ui.update { it.copy(bannedUntil = s.bannedUntil) } }
        }
    }

    fun closeComments() {
        _ui.update { it.copy(openId = null, comments = emptyList()) }
    }

    private fun loadComments(postId: String) {
        viewModelScope.launch {
            try {
                val list = container.feed.comments(postId)
                if (_ui.value.openId == postId) _ui.update { it.copy(comments = list, commentsLoading = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(commentsLoading = false) }
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    // Publicar comentario; onSent limpia la caja de texto solo si el servidor lo aceptó.
    fun send(text: String, onSent: () -> Unit) {
        val postId = _ui.value.openId ?: return
        val body = text.trim()
        if (body.isEmpty()) return
        viewModelScope.launch {
            _ui.update { it.copy(sending = true) }
            try {
                val r = container.feed.addComment(postId, body)
                onSent()
                if (r.blocked) {
                    // No se publicó: lenguaje ofensivo. Se informa el strike (y la suspensión si llegó a 3)
                    _ui.update { it.copy(bannedUntil = r.bannedUntil) }
                    _messages.tryEmit(
                        if (r.bannedUntil != null) AppText.get(R.string.comment_blocked_banned, formatDayTime(r.bannedUntil))
                        else AppText.get(R.string.comment_blocked, (r.strikes ?: 1).coerceAtMost(3)),
                    )
                } else {
                    updatePost(postId) { it.copy(comments = it.comments + 1) }
                    loadComments(postId)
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
        val postId = _ui.value.openId ?: return
        viewModelScope.launch {
            try {
                val r = container.feed.reportComment(comment.id, reason)
                if (r.removed) {
                    _ui.update { s -> s.copy(comments = s.comments.filterNot { it.id == comment.id }) }
                    updatePost(postId) { it.copy(comments = (it.comments - 1).coerceAtLeast(0)) }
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
        val postId = _ui.value.openId ?: return
        viewModelScope.launch {
            try {
                container.feed.deleteComment(comment.id)
                _ui.update { s -> s.copy(comments = s.comments.filterNot { it.id == comment.id }) }
                updatePost(postId) { it.copy(comments = (it.comments - 1).coerceAtLeast(0)) }
                _messages.tryEmit(AppText.get(R.string.feed_comentario_eliminado))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    fun setCommentsEnabled(post: FeedPost, enabled: Boolean) {
        viewModelScope.launch {
            try {
                container.feed.setCommentsEnabled(post.id, enabled)
                updatePost(post.id) { it.copy(commentsEnabled = enabled) }
                _messages.tryEmit(if (enabled) AppText.get(R.string.feed_comentarios_activados) else AppText.get(R.string.feed_comentarios_desactivados))
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    private fun updatePost(id: String, f: (FeedPost) -> FeedPost) {
        _ui.update { s -> s.copy(posts = s.posts.map { if (it.id == id) f(it) else it }) }
    }
}
