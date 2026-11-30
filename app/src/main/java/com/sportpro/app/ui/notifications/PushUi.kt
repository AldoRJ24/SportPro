package com.sportpro.app.ui.notifications

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sportpro.app.R
import com.sportpro.app.core.data.NotificationGroup
import com.sportpro.app.core.data.NotificationRow
import com.sportpro.app.core.data.groupText
import com.sportpro.app.core.data.notificationFamily
import com.sportpro.app.core.data.notificationGroupKey
import com.sportpro.app.core.data.parseInstant
import com.sportpro.app.core.push.NotificationArt
import com.sportpro.app.core.push.Push
import com.sportpro.app.core.push.PushNotifier
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/**
 * Aviso dentro de la app: baja desde arriba cuando llega algo nuevo mientras la persona la usa. Tocarlo
 * lo abre; deslizarlo hacia arriba lo quita. Se va solo a los 4 segundos.
 */
@Composable
fun InAppNotificationBanner(newest: NotificationRow?, onOpen: (NotificationRow) -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<NotificationRow?>(null) }
    var visible by remember { mutableStateOf(false) }
    var lastId by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = rememberHaptics()
    LaunchedEffect(newest?.id) {
        val n = newest ?: return@LaunchedEffect
        val first = lastId == null
        if (n.id == lastId) return@LaunchedEffect
        lastId = n.id
        // Solo lo que acaba de ocurrir: al abrir la app no se anuncia lo antiguo
        val age = System.currentTimeMillis() - (parseInstant(n.createdAt)?.toEpochMilli() ?: 0L)
        if (first || !n.isUnread || age > 60_000) return@LaunchedEffect
        shown = n
        visible = true
        haptics.confirm()
        delay(4_200)
        visible = false
    }
    AnimatedVisibility(
        visible, modifier,
        enter = slideInVertically(spring(dampingRatio = 0.72f, stiffness = 380f)) { -it } + fadeIn(),
        exit = slideOutVertically(spring(stiffness = 500f)) { -it } + fadeOut(),
    ) {
        val n = shown ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(24.dp)
        Row(
            Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
                .shadow(16.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> if (dy < -6) visible = false } }
                .clickable { visible = false; haptics.tap(); onOpen(n) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val accent = Color(NotificationArt.badgeColorOf(n.kind, PushNotifier.color(notificationFamily(n.kind))))
            Box(Modifier.size(46.dp)) {
                val actor = n.actorName
                if (actor != null) {
                    Avatar(actor, n.actorPhoto, 44.dp)
                    Box(Modifier.align(Alignment.BottomEnd).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).padding(2.dp)) { KindCircle(n.kind, accent, 18.dp) }
                } else {
                    KindCircle(n.kind, accent, 46.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val text = groupText(NotificationGroup(notificationGroupKey(n), listOf(n)))
                Text(text?.names ?: n.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text?.rest ?: n.body.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val PREFS = "sportpro_ui"
private const val KEY_ASKED = "push_asked"

/** Explica para qué sirven las notificaciones ANTES de que Android pida el permiso. Una sola vez. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PushPermissionPrimer() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(2_500)   // que primero vea su inicio
        show = Push.enabled && Build.VERSION.SDK_INT >= 33 && !Push.permitted(context) && !prefs.getBoolean(KEY_ASKED, false)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { show = false }
    fun asked() = prefs.edit().putBoolean(KEY_ASKED, true).apply()
    if (!show || Build.VERSION.SDK_INT < 33) return
    ModalBottomSheet(onDismissRequest = { asked(); show = false }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp).navigationBarsPadding().padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(BrandBlueBright, BrandBlue))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Notifications, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
            Text(stringResource(R.string.push_primer_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.push_primer_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Button(onClick = { asked(); launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(stringResource(R.string.push_primer_yes))
            }
            TextButton(onClick = { asked(); show = false }) { Text(stringResource(R.string.push_primer_no)) }
        }
    }
}

/** En los ajustes: si el celular no deja mostrar notificaciones, un acceso directo para activarlas. */
@Composable
fun PushStatusCard() {
    val context = LocalContext.current
    var ok by remember { mutableStateOf(Push.permitted(context)) }
    LifecycleResumeEffect(Unit) {
        ok = Push.permitted(context)
        onPauseOrDispose { }
    }
    val text = when {
        !Push.enabled -> R.string.push_status_unconfigured
        ok -> R.string.push_status_on
        else -> R.string.push_status_off
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = Push.enabled) {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Notifications, null, tint = if (ok && Push.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
