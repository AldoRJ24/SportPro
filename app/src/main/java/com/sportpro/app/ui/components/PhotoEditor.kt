package com.sportpro.app.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sportpro.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Botones «Cambiar foto» y «Quitar», iguales para el club y para un equipo.
 * Galería del sistema → recorte cuadrado de 512 px → [onPicked] recibe el JPEG listo para subir.
 * Solo se muestran a quien tiene permiso; aun así, el servidor vuelve a comprobarlo.
 */
@Composable
fun PhotoButtons(
    hasPhoto: Boolean,
    enabled: Boolean,
    onPicked: (ByteArray) -> Unit,
    onRemove: () -> Unit,
    onReadError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val jpeg = runCatching { withContext(Dispatchers.Default) { prepareAvatarJpeg(context, uri) } }.getOrNull()
                if (jpeg == null) onReadError() else onPicked(jpeg)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            enabled = enabled,
        ) { Text(stringResource(if (hasPhoto) R.string.photo_change else R.string.photo_add)) }
        if (hasPhoto) TextButton(onClick = onRemove, enabled = enabled) { Text(stringResource(R.string.photo_remove)) }
    }
}

/** Fila con la foto grande a la izquierda y, a la derecha, una explicación corta y los botones. */
@Composable
fun PhotoEditorRow(
    name: String,
    crestPath: String?,
    hint: String,
    hasPhoto: Boolean,
    canEdit: Boolean,
    enabled: Boolean,
    onPicked: (ByteArray) -> Unit,
    onRemove: () -> Unit,
    onReadError: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TeamCrest(name, crestPath, size = size)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (canEdit) PhotoButtons(hasPhoto, enabled, onPicked, onRemove, onReadError)
        }
    }
}
