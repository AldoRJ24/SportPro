package com.sportpro.app.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.MatchCancelState
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.ReasonDialog
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.WarnAmber
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MatchCancelViewModel(private val container: AppContainer, private val matchId: String) : ViewModel() {
    private val _state = MutableStateFlow<MatchCancelState?>(null)
    val state: StateFlow<MatchCancelState?> = _state.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            runCatching {
                container.matches.cancelState(matchId)
            }.onSuccess { s -> _state.value = s }
        }
    }

    /** Cancela (rival externo / mis dos equipos) o pide la cancelación al otro DT. */
    fun cancel(reason: String, onMessage: (String) -> Unit, onCancelled: () -> Unit) {
        viewModelScope.launch {
            try {
                val r = container.matches.cancel(matchId, reason)
                if (r == "cancelled") { onMessage(AppText.get(R.string.mc_done)); onCancelled() }
                else onMessage(AppText.get(R.string.mc_requested))
                load()
            } catch (e: Exception) { onMessage(e.friendlyMessage()) }
        }
    }

    /** Aceptar (se cancela) o rechazar / retirar la solicitud pendiente. */
    fun respond(accept: Boolean, onMessage: (String) -> Unit, onCancelled: () -> Unit) {
        viewModelScope.launch {
            try {
                container.matches.cancelRespond(matchId, accept)
                if (accept) { onMessage(AppText.get(R.string.mc_done)); onCancelled() }
                load()
            } catch (e: Exception) { onMessage(e.friendlyMessage()) }
        }
    }
}

/**
 * Bloque de cancelación en un partido programado:
 *  - si el otro DT pidió cancelar: su motivo y «Aceptar cancelación» / «Seguir con el partido»;
 *  - si lo pedí yo: «Esperando al otro entrenador» y «Retirar solicitud»;
 *  - si no hay nada pendiente: «Cancelar partido» (con motivo). Si hace falta acuerdo, se pide.
 */
@Composable
fun MatchCancelBlock(matchId: String, onMessage: (String) -> Unit, onCancelled: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: MatchCancelViewModel = viewModel(key = "cancel-$matchId") { MatchCancelViewModel(container, matchId) }
    val s by vm.state.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    val state = s ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        when {
            state.pending && state.canRespond -> Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(WarnAmber.copy(alpha = 0.12f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.mc_asked_by, state.requestedByName.orEmpty()), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.mc_reason, state.reason.orEmpty()), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.respond(false, onMessage, onCancelled) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.mc_keep)) }
                    Button(
                        onClick = { vm.respond(true, onMessage, onCancelled) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.mc_accept)) }
                }
            }
            state.pending && state.requestedByMe -> Row(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.mc_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(top = 12.dp))
                TextButton(onClick = { vm.respond(false, onMessage, onCancelled) }) { Text(stringResource(R.string.mc_withdraw)) }
            }
            state.canCancel -> TextButton(onClick = { asking = true }) {
                Text(stringResource(if (state.needsAgreement) R.string.mc_ask else R.string.mc_cancel), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (asking) {
        ReasonDialog(
            title = stringResource(if (state.needsAgreement) R.string.mc_ask_title else R.string.mc_cancel_title),
            onDismiss = { asking = false },
            onSubmit = { reason -> asking = false; vm.cancel(reason, onMessage, onCancelled) },
        )
    }
}
