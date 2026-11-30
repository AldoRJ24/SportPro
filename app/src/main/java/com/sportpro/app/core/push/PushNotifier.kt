package com.sportpro.app.core.push

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import com.sportpro.app.MainActivity
import com.sportpro.app.R
import com.sportpro.app.SupabaseProvider
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.NotificationFamily
import com.sportpro.app.core.data.NotificationGroup
import com.sportpro.app.core.data.NotificationRow
import com.sportpro.app.core.data.groupText
import com.sportpro.app.core.data.isSensitiveKind
import com.sportpro.app.core.data.notificationFamily
import com.sportpro.app.core.data.notificationGroupKey
import com.sportpro.app.core.data.parseInstant
import com.sportpro.app.core.data.quoted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Dibuja las notificaciones de Android:
 *  - foto redonda de la persona con una insignia de lo que hizo (corazón, comentario, @, seguir);
 *  - partido en vivo: un cartel con los dos escudos y el marcador;
 *  - foto de la publicación al desplegar; comentarios como conversación;
 *  - lo que cuenta lo mismo se junta en una sola («Ana, Luis y 3 más») y se actualiza sin volver a sonar;
 *  - convocatoria con botones para responder sin abrir la app;
 *  - en la pantalla bloqueada, lo de familia y dinero no muestra su contenido.
 */
object PushNotifier {
    private const val ID = 7

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        NotificationFamily.entries.forEach { f ->
            manager.createNotificationChannel(
                NotificationChannel(
                    f.name.lowercase(), AppText.get(channelName(f)),
                    if (f == NotificationFamily.MATCHES || f == NotificationFamily.MESSAGES) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = AppText.get(channelDescription(f))
                    enableVibration(true)
                    vibrationPattern = if (f == NotificationFamily.MATCHES) longArrayOf(0, 40, 70, 60) else longArrayOf(0, 30)
                    lightColor = color(f)
                    setShowBadge(true)
                },
            )
        }
    }

    private fun channelName(f: NotificationFamily) = when (f) {
        NotificationFamily.MESSAGES -> R.string.chat_title
        NotificationFamily.SOCIAL -> R.string.push_channel_social
        NotificationFamily.MATCHES -> R.string.push_channel_matches
        NotificationFamily.CLUB -> R.string.push_channel_club
        NotificationFamily.PAYMENTS -> R.string.push_channel_payments
    }

    private fun channelDescription(f: NotificationFamily) = when (f) {
        NotificationFamily.MESSAGES -> R.string.push_channel_messages_desc
        NotificationFamily.SOCIAL -> R.string.push_channel_social_desc
        NotificationFamily.MATCHES -> R.string.push_channel_matches_desc
        NotificationFamily.CLUB -> R.string.push_channel_club_desc
        NotificationFamily.PAYMENTS -> R.string.push_channel_payments_desc
    }

    fun color(f: NotificationFamily): Int = when (f) {
        NotificationFamily.MESSAGES -> 0xFF3B6FF6.toInt()
        NotificationFamily.SOCIAL -> 0xFF1D4ED8.toInt()
        NotificationFamily.MATCHES -> 0xFFE02D3C.toInt()
        NotificationFamily.CLUB -> 0xFF0E9F6E.toInt()
        NotificationFamily.PAYMENTS -> 0xFFB7791F.toInt()
    }

    /** [recent]: mis últimos avisos, para juntar los que todavía no leí y cuentan lo mismo. */
    @SuppressLint("MissingPermission")   // quien llama ya comprobó Push.permitted
    suspend fun show(context: Context, container: AppContainer, row: NotificationRow, recent: List<NotificationRow>) {
        val key = notificationGroupKey(row)
        val group = NotificationGroup(key, recent.filter { it.isUnread && notificationGroupKey(it) == key }.ifEmpty { listOf(row) })
        val notification = build(context, container, group)
        val manager = NotificationManagerCompat.from(context)
        manager.notify(key, ID, notification)
        // Resumen por familia: Android las apila juntas bajo un solo encabezado
        val family = notificationFamily(row.kind)
        manager.notify(
            "summary-" + family.name, ID,
            NotificationCompat.Builder(context, family.name.lowercase())
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(color(family))
                .setContentTitle(AppText.get(channelName(family)))
                .setGroup(family.name)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(open(context, null, "summary-" + family.name))
                .build(),
        )
    }

    fun dismiss(context: Context, tag: String?) {
        if (tag != null) NotificationManagerCompat.from(context).cancel(tag, ID)
    }

    internal suspend fun build(context: Context, container: AppContainer, group: NotificationGroup): android.app.Notification {
        val row = group.first
        val family = notificationFamily(row.kind)
        val accent = color(family)
        val text = groupText(group)
        val title: CharSequence = text?.names ?: row.title
        val body: CharSequence = when {
            text != null -> text.rest
            group.rows.size > 1 -> AppText.get(R.string.notif_group_more, row.body.orEmpty(), group.rows.size - 1)
            else -> row.body.orEmpty()
        }
        val avatar = group.actors.firstOrNull()?.let { a -> NotificationArt.avatar(a.actorName.orEmpty(), download(SupabaseProvider.avatarUrl(a.actorPhoto))) }
        val icon = NotificationArt.badged(context, avatar, row.kind, accent)

        val builder = NotificationCompat.Builder(context, family.name.lowercase())
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accent)
            .setContentTitle(bold(title))
            .setContentText(body)
            .setLargeIcon(icon)
            .setWhen(parseInstant(row.createdAt)?.toEpochMilli() ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(group.rows.size > 1)
            .setNumber(group.rows.size)
            .setGroup(family.name)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setCategory(if (family == NotificationFamily.SOCIAL) NotificationCompat.CATEGORY_SOCIAL else NotificationCompat.CATEGORY_EVENT)
            .setPriority(if (family == NotificationFamily.MATCHES) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open(context, row.id, group.key))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (isSensitiveKind(row.kind)) {
            builder.setPublicVersion(
                NotificationCompat.Builder(context, family.name.lowercase())
                    .setSmallIcon(R.drawable.ic_notification).setColor(accent)
                    .setContentTitle(AppText.get(R.string.app_name))
                    .setContentText(AppText.get(R.string.push_public_text)).build(),
            )
        }

        when {
            row.kind == "chat_message" -> {
                // El texto se pide aquí, con la sesión del celular: nunca pasó por Google
                val chatId = row.dataString("conversation_id")
                val face = avatar ?: NotificationArt.avatar(row.title, null)
                val sender = Person.Builder().setName(row.title).setIcon(IconCompat.createWithBitmap(face)).setKey(row.actorId).build()
                val unread = chatId?.let { runCatching { container.chat.messages(it, limit = 8) }.getOrNull() }.orEmpty()
                    .takeWhile { !it.mine }.filterNot { it.deleted }.take(6)
                val style = NotificationCompat.MessagingStyle(Person.Builder().setName(AppText.get(R.string.push_me)).build())
                if (unread.isEmpty()) style.addMessage(row.body.orEmpty(), System.currentTimeMillis(), sender)
                unread.reversed().forEach { m -> style.addMessage(com.sportpro.app.ui.chat.previewOf(m), parseInstant(m.createdAt)?.toEpochMilli() ?: 0L, sender) }
                builder.setStyle(style).setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH).setOnlyAlertOnce(false)
                if (chatId != null && unread.isNotEmpty()) {
                    // Responder sin abrir la app
                    builder.addAction(
                        NotificationCompat.Action.Builder(0, AppText.get(R.string.push_reply), reply(context, group, chatId))
                            .addRemoteInput(androidx.core.app.RemoteInput.Builder(PushActionReceiver.KEY_REPLY).setLabel(AppText.get(R.string.chat_placeholder)).build())
                            .setAllowGeneratedReplies(true).build(),
                    )
                }
            }
            row.kind == "match_live" -> {
                val match = row.dataString("match_id")?.let { runCatching { container.matches.getMatch(it) }.getOrNull() }
                if (match != null) {
                    val banner = NotificationArt.matchBanner(
                        match.homeName, match.awayName, match.homeScore, match.awayScore,
                        download(SupabaseProvider.academyLogoUrl(match.home?.crestPath)), download(SupabaseProvider.academyLogoUrl(match.away?.crestPath)),
                        AppText.get(R.string.story_live),
                    )
                    builder.setContentTitle(bold("${match.homeName}  ${match.homeScore} - ${match.awayScore}  ${match.awayName}"))
                        .setStyle(NotificationCompat.BigPictureStyle().bigPicture(banner).setSummaryText(body))
                }
                builder.addAction(0, AppText.get(R.string.push_watch_live), open(context, row.id, group.key))
            }
            row.kind == "post_comment" && group.actors.isNotEmpty() -> {
                val me = Person.Builder().setName(AppText.get(R.string.push_me)).build()
                val style = NotificationCompat.MessagingStyle(me)
                    .setConversationTitle(AppText.get(R.string.push_comments_title)).setGroupConversation(false)
                group.rows.take(6).reversed().forEach { n ->
                    val face = NotificationArt.avatar(n.actorName.orEmpty(), download(SupabaseProvider.avatarUrl(n.actorPhoto)))
                    style.addMessage(
                        quoted(n.body), parseInstant(n.createdAt)?.toEpochMilli() ?: 0L,
                        Person.Builder().setName(n.actorName.orEmpty().ifBlank { "·" }).setIcon(IconCompat.createWithBitmap(face)).build(),
                    )
                }
                builder.setStyle(style).addAction(0, AppText.get(R.string.push_reply), open(context, row.id, group.key))
            }
            row.postThumb != null -> {
                val picture = download(container.feed.mediaUrl(row.postThumb))
                if (picture != null) {
                    builder.setStyle(NotificationCompat.BigPictureStyle().bigPicture(NotificationArt.framed(picture)).bigLargeIcon(icon).setSummaryText(body))
                }
            }
            else -> builder.setStyle(NotificationCompat.BigTextStyle().bigText(body).setBigContentTitle(bold(title)))
        }

        val callup = row.dataString("callup_id")
        if (row.kind == "callup" && callup != null) {
            builder.addAction(0, AppText.get(R.string.push_callup_yes), action(context, group, 1, callup, true))
            builder.addAction(0, AppText.get(R.string.push_callup_no), action(context, group, 2, callup, false))
        } else {
            builder.addAction(0, AppText.get(R.string.push_mark_read), action(context, group, 3, null, false))
        }
        return builder.build()
    }

    private fun bold(text: CharSequence) = SpannableString(text).apply { setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }

    private fun open(context: Context, id: String?, tag: String): PendingIntent = PendingIntent.getActivity(
        context, tag.hashCode(),
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = "com.sportpro.app.OPEN_NOTIFICATION.$tag"
            if (id != null) putExtra(PushLinks.EXTRA_ID, id)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, group: NotificationGroup, code: Int, callup: String?, accept: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context, group.key.hashCode() * 31 + code,
        Intent(context, PushActionReceiver::class.java).apply {
            action = "com.sportpro.app.NOTIFICATION.$code.${group.key}"
            putExtra(PushActionReceiver.EXTRA_IDS, group.rows.map { it.id }.toTypedArray())
            putExtra(PushActionReceiver.EXTRA_CALLUP, callup)
            putExtra(PushActionReceiver.EXTRA_ACCEPT, accept)
            putExtra(PushActionReceiver.EXTRA_TAG, group.key)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun reply(context: Context, group: NotificationGroup, chatId: String): PendingIntent = PendingIntent.getBroadcast(
        context, group.key.hashCode() * 31 + 7,
        Intent(context, PushActionReceiver::class.java).apply {
            action = "com.sportpro.app.NOTIFICATION.reply.${group.key}"
            putExtra(PushActionReceiver.EXTRA_IDS, group.rows.map { it.id }.toTypedArray())
            putExtra(PushActionReceiver.EXTRA_CHAT, chatId)
            putExtra(PushActionReceiver.EXTRA_TAG, group.key)
        },
        // Mutable: Android agrega aquí el texto escrito. El destino es fijo (componente propio)
        PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
    )

    private suspend fun download(url: String?): Bitmap? = if (url == null) null else withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 4_000
            conn.readTimeout = 5_000
            try {
                if (conn.responseCode == 200) conn.inputStream.use { BitmapFactory.decodeStream(it) } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
