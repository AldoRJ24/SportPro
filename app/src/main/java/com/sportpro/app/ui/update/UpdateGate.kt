package com.sportpro.app.ui.update

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sportpro.app.BuildConfig
import com.sportpro.app.R
import com.sportpro.app.core.update.AppUpdate
import com.sportpro.app.core.update.UpdateInfo
import com.sportpro.app.core.update.UpdateNeed
import com.sportpro.app.core.update.UpdateStep
import com.sportpro.app.core.update.updateNeed
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import kotlinx.coroutines.launch

/** Tiempo fuera de la app a partir del cual, al volver, puede aparecer la actualización obligatoria. */
private const val AWAY_MS = 30 * 60_000L

/**
 * Puerta de actualización, por delante de toda la app (también sin sesión).
 *  - Obligatoria: no se puede seguir hasta actualizar. Solo aparece al ABRIR la app o al volver después
 *    de media hora: nunca corta a un entrenador que está registrando un partido.
 *  - Opcional: una hoja que se puede dejar para después.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val info by AppUpdate.info.collectAsStateWithLifecycle()
    var required by rememberSaveable { mutableStateOf(false) }
    var offer by rememberSaveable { mutableStateOf(false) }
    var leftAt by remember { mutableStateOf(0L) }
    val prefs = remember { context.getSharedPreferences("sportpro_update", Context.MODE_PRIVATE) }

    LifecycleResumeEffect(Unit) {
        val away = leftAt == 0L || System.currentTimeMillis() - leftAt > AWAY_MS
        if (away) {
            scope.launch {
                when (AppUpdate.check()) {
                    UpdateNeed.REQUIRED -> required = true
                    UpdateNeed.OPTIONAL -> offer = prefs.getInt("skipped", 0) < (AppUpdate.info.value?.versionCode ?: 0)
                    UpdateNeed.NONE -> { required = false; offer = false }
                }
            }
        }
        onPauseOrDispose { leftAt = System.currentTimeMillis() }
    }

    val target = info
    if (required && target != null && updateNeed(BuildConfig.VERSION_CODE, target) == UpdateNeed.REQUIRED) {
        BackHandler { (context as? android.app.Activity)?.moveTaskToBack(true) }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding(), contentAlignment = Alignment.Center) {
            UpdateContent(target, required = true, onLater = null)
        }
        return
    }
    content()
    if (offer && target != null) {
        val later = { prefs.edit().putInt("skipped", target.versionCode).apply(); offer = false }
        ModalBottomSheet(onDismissRequest = later) {
            Box(Modifier.navigationBarsPadding()) { UpdateContent(target, required = false, onLater = later) }
        }
    }
}

@Composable
private fun UpdateContent(info: UpdateInfo, required: Boolean, onLater: (() -> Unit)?) {
    val context = LocalContext.current
    val step by AppUpdate.step.collectAsStateWithLifecycle()
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Al volver de Ajustes: si dio el permiso, sigue solo
        AppUpdate.reset()
        if (context.packageManager.canRequestPackageInstalls()) AppUpdate.start(context)
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(92.dp).clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(BrandBlueBright, BrandBlue))),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(64.dp)) }
        Text(
            stringResource(if (required) R.string.update_required_title else R.string.update_optional_title),
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.update_versions, BuildConfig.VERSION_NAME, info.versionName) +
                if (info.size > 0) " · " + stringResource(R.string.update_size, info.size / 1024f / 1024f) else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        if (required) Text(stringResource(R.string.update_required_body), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (info.notes.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.titleSmall)
                Text(info.notes, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(4.dp))
        when (val s = step) {
            is UpdateStep.Downloading -> {
                val p by animateFloatAsState(s.progress, label = "update")
                LinearProgressIndicator({ p }, Modifier.fillMaxWidth().height(8.dp))
                Text(stringResource(R.string.update_downloading, (s.progress * 100).toInt()), style = MaterialTheme.typography.labelLarge)
            }
            UpdateStep.Installing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp))
                Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
            UpdateStep.NeedsPermission -> {
                Text(stringResource(R.string.update_permission_body), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(
                    onClick = { allow.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text(stringResource(R.string.update_permission_button)) }
            }
            else -> {
                if (s is UpdateStep.Failed) Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(onClick = { AppUpdate.start(context) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text(stringResource(if (s is UpdateStep.Failed) R.string.common_reintentar else R.string.update_now))
                }
                if (onLater != null) TextButton(onClick = onLater) { Text(stringResource(R.string.push_primer_no)) }
            }
        }
    }
}

/** Para «Buscar actualizaciones» del menú: hoja con el resultado. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckUpdatesSheet(onDismiss: () -> Unit) {
    var done by remember { mutableStateOf(false) }
    val info by AppUpdate.info.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        AppUpdate.check(force = true)
        done = true
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
            val target = info
            when {
                target != null -> UpdateContent(target, required = false, onLater = onDismiss)
                else -> Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!done) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        stringResource(if (!done) R.string.update_checking else if (AppUpdate.supported) R.string.update_none else R.string.update_debug),
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                    Text(stringResource(R.string.update_current, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
