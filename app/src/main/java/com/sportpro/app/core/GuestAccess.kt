package com.sportpro.app.core

import android.content.Context
import android.content.SharedPreferences
import com.sportpro.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modo invitado: mirar la comunidad sin cuenta. Solo recuerda en este celular que la persona eligió entrar
 * así; lo que puede ver lo decide el servidor (migración 037).
 */
object GuestMode {
    private const val KEY = "guest_mode"
    private var prefs: SharedPreferences? = null
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun install(context: Context) {
        prefs = context.getSharedPreferences("sportpro_ui", Context.MODE_PRIVATE)
        _on.value = prefs?.getBoolean(KEY, false) == true
    }

    fun set(on: Boolean) {
        _on.value = on
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
    }
}

/**
 * Enlaces de publicaciones compartidas: https://…/p/ID (página web) o sportpro://post/ID (abre la app).
 * El id no da permiso de nada: al abrirla, el servidor decide si quien la abre puede verla.
 */
object PostLinks {
    const val HOST = "post"
    private val uuid = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun linkFor(postId: String, base: String = BuildConfig.REFEREE_WEB_URL): String {
        val web = base.trim().trimEnd('/')
        return if (web.startsWith("https://")) "$web/p/$postId" else "${InviteLinks.SCHEME}://$HOST/$postId"
    }

    /** Id de la publicación si [raw] es un enlace de publicación; null si es otra cosa. */
    fun parse(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        val ours = text.startsWith("${InviteLinks.SCHEME}://$HOST/") || (text.startsWith("https://") && "/p/" in text)
        if (!ours) return null
        val id = text.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        return id.takeIf { uuid.matches(it) }?.lowercase()
    }

    fun offer(raw: String?) {
        parse(raw)?.let { _pending.value = it }
    }

    /** Para volver a una publicación después de registrarse. */
    fun offerId(postId: String) {
        _pending.value = postId
    }

    fun consume(): String? = _pending.value.also { _pending.value = null }
}
