package com.sportpro.app.ui.feed

import androidx.compose.ui.graphics.Color

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.ui.unit.sp

import androidx.compose.ui.focus.focusRequester

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.res.stringResource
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.material3.Switch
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
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.PostComment
import com.sportpro.app.core.data.timeAgo
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.theme.LiveRed

private fun audienceLabel(visibility: String?): String = when (visibility) {
    "public" -> AppText.get(R.string.post_card_publico)
    "academy" -> AppText.get(R.string.post_card_academia)
    else -> AppText.get(R.string.post_card_equipo)
}

private fun likesLabel(n: Int): String = AppText.plural(R.plurals.post_card_likes, n)

private fun commentsLabel(p: FeedPost): String = when {
    p.comments == 0 && p.commentsEnabled -> AppText.get(R.string.post_card_comentar)
    p.comments == 0 -> AppText.get(R.string.post_card_comentarios_desactivados)
    else -> AppText.plural(R.plurals.post_card_view_comments, p.comments)
}

/**
 * Publicación en Inicio (estilo Instagram): autor + hace cuánto + audiencia, marcador del partido
 * (toca para abrirlo), texto del resumen (toca para expandir), me gusta y comentarios.
 */
@Composable
fun PostCard(
    post: FeedPost,
    nowMs: Long,
    onLike: () -> Unit,
    onComments: () -> Unit,
    onOpenMatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(post.matchId) { mutableStateOf(false) }
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Cabecera: quién publicó, academia, hace cuánto y para quién es visible
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(post.authorName, post.authorAvatar, size = 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(post.authorName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(post.academyName, timeAgo(post.publishedAt, nowMs).ifBlank { null }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Pill(audienceLabel(post.visibility), MaterialTheme.colorScheme.secondary)
            }
            // Marcador final del partido (abre el detalle con la cronología)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(onClick = onOpenMatch)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TeamCrest(post.homeName, post.homeCrest, size = 32.dp)
                Spacer(Modifier.width(8.dp))
                Text(post.homeName, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${post.homeScore} - ${post.awayScore}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Text(
                    post.awayName, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                TeamCrest(post.awayName, post.awayCrest, size = 32.dp)
            }
            Text(
                post.text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { expanded = !expanded },
            )
            Text(
                stringResource(R.string.post_card_resumen_generado_con_ia_y),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Acciones: me gusta y comentarios
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onLike) {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = if (post.liked) stringResource(R.string.post_card_quitar_me_gusta) else stringResource(R.string.post_card_me_gusta),
                        tint = if (post.liked) LiveRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(likesLabel(post.likes), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onComments) { Text(commentsLabel(post)) }
            }
        }
    }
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
    /** Suspensión vigente para comentar (null = puede comentar). */
    bannedUntil: String? = null,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by rememberSaveable(post.matchId) { mutableStateOf("") }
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
                if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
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
                        Avatar(c.authorName, c.authorAvatar, size = 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.authorName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(6.dp))
                                Text(timeAgo(c.createdAt, nowMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (c.userId == post.authorId) {
                                    Text(" · " + stringResource(R.string.comments_author), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(c.body, style = MaterialTheme.typography.bodyMedium)
                            if (post.commentsEnabled && bannedUntil == null) {
                                Text(
                                    stringResource(R.string.comments_reply),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp).clickable {
                                        text = "@" + c.authorName.substringBefore(' ') + " "
                                        runCatching { focus.requestFocus() }
                                    },
                                )
                            }
                        }
                        // Corazón con contador (a la derecha, como en Instagram)
                        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { onLikeComment(c) }, modifier = Modifier.size(32.dp)) {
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
            comment = c,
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
 * Reportar un comentario: se elige UN motivo (obligatorio) y se envía. Con 3 reportes de
 * personas distintas el servidor lo elimina y le avisa al autor.
 */
@Composable
private fun ReportDialog(comment: PostComment, onDismiss: () -> Unit, onSend: (ReportReason) -> Unit) {
    var reason by remember { mutableStateOf<ReportReason?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.comment_report_title)) },
        text = {
            Column {
                Text(
                    "«" + comment.body.take(120) + "»",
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
