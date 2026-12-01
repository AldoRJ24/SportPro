package com.sportpro.app.ui.feed

import androidx.compose.ui.graphics.Color
import com.sportpro.app.core.data.PostAudience
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.animateContentSize

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.ui.unit.sp

import androidx.compose.ui.focus.focusRequester

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.res.stringResource
import com.sportpro.app.ui.theme.rememberHaptics
import com.sportpro.app.ui.components.SkeletonComments
import com.sportpro.app.R
import com.sportpro.app.core.AppText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.AlertDialog
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.size
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.formatDayTime
import androidx.compose.material3.OutlinedTextField
import com.sportpro.app.ui.components.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sportpro.app.core.PostLinks
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.ui.navigation.LocalGuestGate
import com.sportpro.app.core.data.PostComment
import com.sportpro.app.core.data.timeAgo
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.theme.LiveRed

/** Etiqueta de quién puede ver la publicación. */
fun audienceLabel(visibility: String?): String = when (visibility) {
    PostAudience.PUBLIC.code -> AppText.get(R.string.post_card_publico)
    PostAudience.FOLLOWERS.code -> AppText.get(R.string.post_audience_followers)
    PostAudience.CLUB.code -> AppText.get(R.string.post_audience_club)
    else -> AppText.get(R.string.post_card_equipo)
}

private fun likesLabel(n: Int): String = AppText.plural(R.plurals.post_card_likes, n)

private fun commentsLabel(p: FeedPost): String = when {
    p.comments == 0 && p.commentsEnabled -> AppText.get(R.string.post_card_comentar)
    p.comments == 0 -> AppText.get(R.string.post_card_comentarios_desactivados)
    else -> AppText.plural(R.plurals.post_card_view_comments, p.comments)
}

/** Lo que se puede hacer con una publicación. [onOpenProfile] recibe el tipo (user, academy, team) y el id. */
class PostActions(
    val onLike: (FeedPost) -> Unit,
    val onComments: (FeedPost) -> Unit,
    val onSave: (FeedPost) -> Unit,
    val onEdit: (FeedPost, String) -> Unit,
    val onDelete: (FeedPost) -> Unit,
    val onReport: (FeedPost, ReportReason) -> Unit,
    val onCommentsEnabled: (FeedPost, Boolean) -> Unit,
    val onOpenMatch: (String) -> Unit,
    val onOpenProfile: (String, String) -> Unit,
    val onMention: (String) -> Unit,
    val onTag: (String) -> Unit,
    val onBlock: (FeedPost) -> Unit,
    /** null = no se puede compartir nada; si no, [canShare] dice si esa publicación se puede. */
    val onShare: ((FeedPost) -> Unit)? = null,
    val canShare: (FeedPost) -> Boolean = { true },
)

/** Acciones conectadas a [vm]; solo cambia a dónde se navega. */
@Composable
fun rememberPostActions(
    vm: FeedViewModel,
    onOpenMatch: (String) -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenTag: (String) -> Unit,
): PostActions {
    val share = LocalPostSharing.current
    // Sin cuenta, participar abre «Únete a SportPro»
    val gate = LocalGuestGate.current
    return remember(vm, share, gate) {
        fun guard(action: (FeedPost) -> Unit): (FeedPost) -> Unit = if (gate == null) action else { post -> gate(post.id) }
        PostActions(
            onLike = guard(vm::toggleLike), onComments = guard(vm::openComments), onSave = guard(vm::toggleSave), onEdit = vm::editPost,
            onDelete = vm::deletePost, onReport = vm::reportPost, onCommentsEnabled = vm::setCommentsEnabled,
            onOpenMatch = onOpenMatch, onOpenProfile = onOpenProfile,
            onMention = { name -> vm.openMention(name) { onOpenProfile("user", it) } }, onTag = onOpenTag, onBlock = vm::block,
            onShare = share?.share, canShare = { share?.allows(it) == true },
        )
    }
}

/**
 * Cómo se comparte una publicación. [canMessage]: puede mandarla por mensaje a gente de su club. Fuera de la app
 * solo sale el enlace de las que son para todos: las demás no las podría abrir nadie.
 */
class PostSharing(val canMessage: Boolean, val share: (FeedPost) -> Unit) {
    fun allows(post: FeedPost) = canMessage || post.isPublic
}

val LocalPostSharing = androidx.compose.runtime.staticCompositionLocalOf<PostSharing?> { null }

/** Menú de compartir de Android (WhatsApp, correo…) con el enlace de la publicación. */
fun sharePostLink(context: android.content.Context, post: FeedPost) {
    val who = post.academyName ?: post.authorName
    val text = (if (who != null) context.getString(R.string.share_post_text, who) else context.getString(R.string.share_post_text_plain)) + "\n" + PostLinks.linkFor(post.id)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(android.content.Intent.createChooser(send, context.getString(R.string.share_post_title))) }
}

/**
 * Publicación (estilo Instagram): quién publica (tocarlo abre su perfil), fotos, video o marcador del
 * partido, me gusta, comentar, guardar y el texto. El menú ⋮ trae solo lo que esa persona puede hacer.
 */
@Composable
fun PostCard(
    post: FeedPost,
    nowMs: Long,
    playing: Boolean,
    actions: PostActions,
    modifier: Modifier = Modifier,
    /** Video con barra para adelantar (pantalla de una sola publicación). */
    controls: Boolean = false,
) {
    var expanded by rememberSaveable(post.id) { mutableStateOf(controls) }
    val haptics = rememberHaptics()
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column {
            PostHeader(post, nowMs, actions)
            if (post.media.isNotEmpty()) {
                PostMediaBlock(post.media, playing, onDoubleTap = { if (!post.liked) actions.onLike(post) }, controls = controls)
            }
            if (post.isSummary) ScoreRow(post, actions)
            // Me gusta, comentar y guardar
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { haptics.toggle(!post.liked); actions.onLike(post) }) {
                    Icon(
                        if (post.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(if (post.liked) R.string.post_card_quitar_me_gusta else R.string.post_card_me_gusta),
                        tint = if (post.liked) LiveRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { haptics.select(); actions.onComments(post) }) {
                    Icon(painterResource(R.drawable.ic_comment), contentDescription = stringResource(R.string.post_card_comentarios), modifier = Modifier.size(23.dp))
                }
                actions.onShare?.takeIf { actions.canShare(post) }?.let { share ->
                    IconButton(onClick = { haptics.select(); share(post) }) {
                        Icon(painterResource(R.drawable.ic_send), contentDescription = stringResource(R.string.chat_share_title), modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { haptics.toggle(!post.saved); actions.onSave(post) }) {
                    Icon(
                        painterResource(if (post.saved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border),
                        contentDescription = stringResource(if (post.saved) R.string.post_unsave else R.string.post_save),
                        tint = if (post.saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (post.likes > 0) Text(likesLabel(post.likes), style = MaterialTheme.typography.labelLarge)
                if (post.text.isNotBlank()) {
                    RichText(
                        post.text, onMention = actions.onMention, onTag = actions.onTag,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        modifier = Modifier.animateContentSize().clickable(
                            interactionSource = null, indication = null,
                        ) { expanded = !expanded },
                    )
                }
                if (post.isSummary) {
                    Text(
                        stringResource(R.string.post_card_resumen_generado_con_ia_y),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    commentsLabel(post),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable { actions.onComments(post) },
                )
            }
        }
    }
}

/** Foto, nombre, club, hace cuánto, para quién es y el menú ⋮. */
@Composable
private fun PostHeader(post: FeedPost, nowMs: Long, actions: PostActions) {
    val haptics = rememberHaptics()
    val name = post.authorName ?: post.academyName.orEmpty()
    val openAuthor = {
        haptics.select()
        post.authorId?.let { actions.onOpenProfile("user", it) }
        Unit
    }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf(false) }
    Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, post.authorAvatar, size = 40.dp, modifier = Modifier.clip(CircleShape).clickable(onClick = openAuthor))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(onClick = openAuthor))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // El club también se toca: abre su perfil
                post.academyName?.let { club ->
                    Text(
                        club,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).clickable { post.academyId?.let { actions.onOpenProfile("academy", it) } },
                    )
                }
                val ago = timeAgo(post.publishedAt, nowMs)
                Text(
                    (if (ago.isBlank()) "" else " · $ago") + if (post.edited) " · " + stringResource(R.string.post_edited_tag) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Pill(
            if (post.visibility == PostAudience.TEAM.code && !post.isSummary && post.teamName != null) post.teamName else audienceLabel(post.visibility),
            MaterialTheme.colorScheme.secondary,
        )
        Box {
            val canBlock = !post.isMine && !post.isSummary && post.authorId != null && LocalGuestGate.current == null
            val hasMenu = post.canEdit || post.canDelete || post.canReport || post.canModerate || canBlock
            if (hasMenu) {
                IconButton(onClick = { haptics.select(); menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.post_options)) }
            } else {
                Spacer(Modifier.width(10.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (post.canEdit) DropdownMenuItem(text = { Text(stringResource(R.string.post_edit)) }, onClick = { menu = false; editing = true })
                if (post.canModerate) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (post.commentsEnabled) R.string.post_comments_off else R.string.post_comments_on)) },
                        onClick = { menu = false; actions.onCommentsEnabled(post, !post.commentsEnabled) },
                    )
                }
                if (post.canReport) DropdownMenuItem(text = { Text(stringResource(R.string.post_report), color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; reporting = true })
                if (canBlock) DropdownMenuItem(text = { Text(stringResource(R.string.block_x, name), color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; blocking = true })
                if (post.canDelete) DropdownMenuItem(text = { Text(stringResource(R.string.post_delete), color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; deleting = true })
            }
        }
    }
    if (editing) {
        var text by rememberSaveable(post.id) { mutableStateOf(post.text) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.post_edit)) },
            text = { OutlinedTextField(text, { text = it.take(2200) }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp)) },
            confirmButton = { TextButton(onClick = { editing = false; actions.onEdit(post, text) }) { Text(stringResource(R.string.common_save)) } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.post_delete_title)) },
            text = { Text(stringResource(if (post.isMine) R.string.post_delete_mine else R.string.post_delete_other)) },
            confirmButton = { TextButton(onClick = { deleting = false; actions.onDelete(post) }) { Text(stringResource(R.string.post_card_eliminar), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (blocking) BlockDialog(name, onDismiss = { blocking = false }) { blocking = false; actions.onBlock(post) }
    if (reporting) {
        ReportDialog(stringResource(R.string.post_report), post.text, onDismiss = { reporting = false }) { reason ->
            reporting = false
            actions.onReport(post, reason)
        }
    }
}

/** Marcador final del partido (abre el detalle con la cronología). */
@Composable
private fun ScoreRow(post: FeedPost, actions: PostActions) {
    val home = post.homeName.orEmpty()
    val away = post.awayName.orEmpty()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable { post.matchId?.let(actions.onOpenMatch) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TeamCrest(home, post.homeCrest, size = 32.dp)
        Spacer(Modifier.width(8.dp))
        Text(home, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${post.homeScore ?: 0} - ${post.awayScore ?: 0}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Text(
            away, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        TeamCrest(away, post.awayCrest, size = 32.dp)
    }
}

/** Hoja de comentarios de la publicación abierta en [vm] (Inicio, perfiles y publicación suelta). */
@Composable
fun FeedCommentsSheet(vm: FeedViewModel, feed: FeedUi, nowMs: Long, onOpenProfile: (String, String) -> Unit, onOpenTag: (String) -> Unit) {
    feed.openPost?.let { p ->
        CommentsSheet(
            post = p,
            comments = feed.comments,
            loading = feed.commentsLoading,
            sending = feed.sending,
            nowMs = nowMs,
            onDismiss = vm::closeComments,
            onSend = vm::send,
            onDelete = vm::delete,
            onToggleEnabled = { vm.setCommentsEnabled(p, it) },
            onReport = vm::report,
            onLikeComment = vm::toggleCommentLike,
            onOpenUser = { id ->
                vm.closeComments()
                onOpenProfile("user", id)
            },
            onMention = { name -> vm.openMention(name) { vm.closeComments(); onOpenProfile("user", it) } },
            onTag = { vm.closeComments(); onOpenTag(it) },
            bannedUntil = feed.bannedUntil,
        )
    }
}

/** Explica qué pasa al bloquear, antes de hacerlo. */
@Composable
fun BlockDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.block_title, name)) },
        text = { Text(stringResource(R.string.block_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.block_yes), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * Hoja de comentarios al estilo Instagram:
 *  - cada comentario: foto, nombre en negrita + «hace 2 d» (+ «Autor» si es de quien publicó),
 *    el texto, y debajo «Responder»; a la derecha el corazón con su número de «me gusta»;
 *  - mantener presionado un comentario abre sus opciones (reportar o eliminar);
 *  - abajo, una fila de emojis para agregarlos con un toque y la caja «Únete a la conversación…».
 * «Responder» empieza el comentario con «@Nombre», como en Instagram.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CommentsSheet(
    post: FeedPost,
    comments: List<PostComment>,
    loading: Boolean,
    sending: Boolean,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSend: (String, () -> Unit) -> Unit,
    onDelete: (PostComment) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onReport: (PostComment, ReportReason) -> Unit = { _, _ -> },
    onLikeComment: (PostComment) -> Unit = {},
    /** Abrir el perfil de quien comentó. */
    onOpenUser: (String) -> Unit = {},
    onMention: (String) -> Unit = {},
    onTag: (String) -> Unit = {},
    /** Suspensión vigente para comentar (null = puede comentar). */
    bannedUntil: String? = null,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by rememberSaveable(post.id) { mutableStateOf("") }
    var confirm by remember { mutableStateOf<PostComment?>(null) }
    var reporting by remember { mutableStateOf<PostComment?>(null) }
    var options by remember { mutableStateOf<PostComment?>(null) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            // Título centrado, como en Instagram
            Text(
                stringResource(R.string.post_card_comentarios),
                style = MaterialTheme.typography.titleSmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
            if (post.canModerate) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.post_card_como_autor_puedes_eliminar_comentarios),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = post.commentsEnabled, onCheckedChange = onToggleEnabled)
                }
            }
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 440.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (loading) item { SkeletonComments() }
                if (!loading && comments.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.comments_empty_title), style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (post.commentsEnabled) stringResource(R.string.post_card_aun_no_hay_comentarios_se) else stringResource(R.string.post_card_sin_comentarios),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(comments, key = { it.id }) { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = {}, onLongClick = { if (c.canReport || c.canDelete) options = c })
                            .padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Avatar(c.authorName, c.authorAvatar, size = 36.dp, modifier = Modifier.clip(CircleShape).clickable { onOpenUser(c.userId) })
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.authorName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenUser(c.userId) })
                                Spacer(Modifier.width(6.dp))
                                Text(timeAgo(c.createdAt, nowMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (c.userId == post.authorId) {
                                    Text(" · " + stringResource(R.string.comments_author), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            RichText(c.body, onMention = onMention, onTag = onTag)
                            if (post.commentsEnabled && bannedUntil == null) {
                                Text(
                                    stringResource(R.string.comments_reply),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp).clickable {
                                        text = "@" + (c.authorUsername ?: c.authorName.substringBefore(' ')) + " "
                                        runCatching { focus.requestFocus() }
                                    },
                                )
                            }
                        }
                        // Corazón con contador (a la derecha, como en Instagram)
                        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val haptics = rememberHaptics()
                            IconButton(onClick = { haptics.toggle(true); onLikeComment(c) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (c.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = stringResource(R.string.comment_like),
                                    tint = if (c.liked) LiveRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            if (c.likes > 0) Text("${c.likes}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            when {
                !post.commentsEnabled -> Text(
                    stringResource(R.string.post_card_los_comentarios_estan_desactivados_por),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                bannedUntil != null -> Text(
                    stringResource(R.string.comment_banned_until, formatDayTime(bannedUntil)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
                else -> {
                    TokenSuggestions(text, { text = it.take(500) })
                    // Emojis rápidos: un toque los agrega al final del comentario
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        QUICK_EMOJIS.forEach { e ->
                            Text(
                                e,
                                fontSize = 26.sp,
                                modifier = Modifier.clip(CircleShape).clickable { text = (text + e).take(500) }.padding(4.dp),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.TextField(
                            value = text,
                            onValueChange = { text = it.take(500) },
                            placeholder = { Text(stringResource(R.string.comments_placeholder)) },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            colors = androidx.compose.material3.TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            trailingIcon = {
                                if (text.isNotBlank()) {
                                    TextButton(onClick = { onSend(text) { text = "" } }, enabled = !sending) {
                                        Text(stringResource(R.string.post_card_publicar), fontWeight = FontWeight.Bold)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).focusRequester(focus),
                        )
                    }
                }
            }
        }
    }
    // Opciones de un comentario (mantener presionado)
    options?.let { c ->
        AlertDialog(
            onDismissRequest = { options = null },
            title = { Text(c.authorName) },
            text = { Text("«" + c.body.take(120) + "»", style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (c.canReport && !c.reportedByMe) {
                        TextButton(onClick = { options = null; reporting = c }) { Text(stringResource(R.string.comment_report), color = MaterialTheme.colorScheme.error) }
                    }
                    if (c.canDelete) {
                        TextButton(onClick = { options = null; confirm = c }) { Text(stringResource(R.string.post_card_eliminar_comentario), color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { options = null }) { Text(stringResource(R.string.post_card_cancelar)) } },
        )
    }
    reporting?.let { c ->
        ReportDialog(
            title = stringResource(R.string.comment_report_title),
            quote = c.body,
            onDismiss = { reporting = null },
            onSend = { reason ->
                onReport(c, reason)
                reporting = null
            },
        )
    }
    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.post_card_eliminar_comentario_2)) },
            text = {
                Text(
                    if (c.isMine) stringResource(R.string.post_card_se_quitara_tu_comentario)
                    else stringResource(R.string.post_card_se_quitara_el_comentario_de, c.authorName),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(c)
                    confirm = null
                }) { Text(stringResource(R.string.post_card_eliminar)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.post_card_cancelar)) } },
        )
    }
}

/** Emojis de la fila rápida (los mismos de Instagram). */
private val QUICK_EMOJIS = listOf("❤️", "🙌", "🔥", "👏", "😢", "😍", "😮", "😂")

/**
 * Reportar un comentario o una publicación: se elige UN motivo (obligatorio) y se envía. Con 3 reportes de
 * personas distintas el servidor lo elimina y le avisa al autor.
 */
@Composable
internal fun ReportDialog(title: String, quote: String, onDismiss: () -> Unit, onSend: (ReportReason) -> Unit) {
    var reason by remember { mutableStateOf<ReportReason?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (quote.isNotBlank()) Text(
                    "«" + quote.take(120) + "»",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                ReportReason.entries.forEach { r ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = reason == r, onClick = { reason = r }, role = Role.RadioButton)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = reason == r, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(reportReasonLabel(r), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { reason?.let(onSend) }, enabled = reason != null) { Text(stringResource(R.string.comment_report_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.post_card_cancelar)) } },
    )
}

@Composable
private fun reportReasonLabel(r: ReportReason): String = stringResource(
    when (r) {
        ReportReason.OFFENSIVE -> R.string.report_reason_offensive
        ReportReason.HARASSMENT -> R.string.report_reason_harassment
        ReportReason.HATE -> R.string.report_reason_hate
        ReportReason.SPAM -> R.string.report_reason_spam
        ReportReason.INAPPROPRIATE -> R.string.report_reason_inappropriate
        ReportReason.OTHER -> R.string.report_reason_other
    },
)
