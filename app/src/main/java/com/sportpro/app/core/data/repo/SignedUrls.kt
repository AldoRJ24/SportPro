package com.sportpro.app.core.data.repo

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.storage.storage
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours

/** Enlaces temporales (1 hora) de un bucket privado. Storage solo los entrega a quien puede ver el archivo. */
class SignedUrls(private val client: SupabaseClient, private val bucket: String) {
    private class Signed(val url: String, val until: Long)
    private val signed = ConcurrentHashMap<String, Signed>()

    /** null si no puedo verlo o no hay internet. */
    suspend fun url(path: String): String? {
        fresh(path)?.let { return it }
        runCatching { sign(listOf(path)) }
        return fresh(path)
    }

    /** Pide varios de una vez (los que falten). */
    suspend fun sign(paths: List<String>) {
        val missing = paths.distinct().filter { fresh(it) == null }
        if (missing.isEmpty()) return
        val until = System.currentTimeMillis() + 50 * 60_000L   // se renueva 10 minutos antes de vencer
        client.storage.from(bucket).createSignedUrls(1.hours, missing).forEach { s ->
            if (s.signedURL.isNotBlank()) signed[s.path] = Signed(s.signedURL, until)
        }
    }

    private fun fresh(path: String): String? = signed[path]?.takeIf { it.until > System.currentTimeMillis() }?.url

    /** Al cambiar de cuenta no quedan enlaces de la anterior. */
    fun clear() = signed.clear()
}
