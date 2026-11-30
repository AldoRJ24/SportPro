package com.sportpro.app.core.push

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.sportpro.app.BuildConfig
import com.sportpro.app.SportProApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Notificaciones push con Firebase. La configuración sale de app/google-services.json (ver build.gradle.kts):
 * si ese archivo no está, la app compila y funciona igual, solo sin push.
 */
object Push {
    val enabled: Boolean get() = BuildConfig.FIREBASE_APP_ID.isNotBlank()

    /** La app está en pantalla: no se muestra la notificación del sistema (hay un aviso dentro de la app). */
    @Volatile var inForeground: Boolean = false

    /** Chat que está en pantalla: sus mensajes no se anuncian. */
    @Volatile var openChat: String? = null

    fun install(context: Context) {
        PushNotifier.createChannels(context)
        if (!enabled) return
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(
                    context,
                    FirebaseOptions.Builder()
                        .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                        .setApiKey(BuildConfig.FIREBASE_API_KEY)
                        .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                        .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                        .build(),
                )
            }
        }
    }

    /** Registra este celular para la cuenta que tiene la sesión abierta. */
    suspend fun register(app: SportProApp) {
        val token = token() ?: return
        runCatching { app.container?.account?.registerPush(token) }
    }

    /** Antes de cerrar sesión: este celular deja de recibir los avisos de esa cuenta. */
    suspend fun unregister(app: SportProApp) {
        val token = withTimeoutOrNull(3_000) { token() } ?: return
        withTimeoutOrNull(4_000) { runCatching { app.container?.account?.unregisterPush(token) } }
        runCatching { NotificationManagerCompat.from(app).cancelAll() }
    }

    private suspend fun token(): String? {
        if (!enabled) return null
        return suspendCancellableCoroutine { cont ->
            runCatching {
                FirebaseMessaging.getInstance().token.addOnCompleteListener { t -> if (cont.isActive) cont.resume(if (t.isSuccessful) t.result else null) }
            }.onFailure { if (cont.isActive) cont.resume(null) }
        }
    }

    fun permitted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/** Aviso tocado en la barra de Android: MainShell lo abre cuando ya hay sesión. */
object PushLinks {
    const val EXTRA_ID = "sportpro_notification_id"
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()
    fun offer(id: String?) {
        if (id != null) _pending.value = id
    }
    fun clear() {
        _pending.value = null
    }
}

/** Recibe de Firebase solo el id del aviso; el contenido se pide a Supabase con la sesión del celular. */
class SportProMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = application as SportProApp
        app.container?.appScope?.launch { runCatching { app.container?.account?.registerPush(token) } }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val id = message.data["id"] ?: return
        if (Push.inForeground || !Push.permitted(this)) return
        val container = (application as SportProApp).container ?: return
        // Ya corre en un hilo propio de Firebase, con unos 20 s de plazo
        runBlocking {
            withTimeoutOrNull(15_000) {
                runCatching {
                    container.auth.awaitReady()
                    val rows = container.account.notifications(limit = 40)
                    // Los mensajes no están en la lista de la campana: se piden por su id
                    val row = rows.firstOrNull { it.id == id } ?: container.account.notification(id) ?: return@runCatching
                    if (row.isUnread) PushNotifier.show(this@SportProMessagingService, container, row, rows)
                }
            }
        }
    }
}

/** Botones de la notificación: confirmar o rechazar una convocatoria, o marcar como leída. */
class PushActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as SportProApp).container ?: return
        val ids = intent.getStringArrayExtra(EXTRA_IDS)?.toList().orEmpty()
        val callup = intent.getStringExtra(EXTRA_CALLUP)
        val tag = intent.getStringExtra(EXTRA_TAG)
        val done = goAsync()
        container.appScope.launch {
            try {
                container.auth.awaitReady()
                val chat = intent.getStringExtra(EXTRA_CHAT)
                val text = androidx.core.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.trim()
                if (chat != null && !text.isNullOrEmpty()) {
                    container.chat.send(java.util.UUID.randomUUID().toString(), chat, "text", text.take(2000))
                    container.chat.read(chat)
                }
                if (callup != null) container.club.respondCallup(callup, intent.getBooleanExtra(EXTRA_ACCEPT, false))
                container.account.markRead(ids)
                PushNotifier.dismiss(context, tag)
            } catch (e: Exception) {
                // Sin conexión: la notificación se queda para intentarlo otra vez
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        const val EXTRA_IDS = "ids"
        const val EXTRA_CHAT = "chat"
        const val KEY_REPLY = "reply"
        const val EXTRA_CALLUP = "callup"
        const val EXTRA_ACCEPT = "accept"
        const val EXTRA_TAG = "tag"
    }
}
