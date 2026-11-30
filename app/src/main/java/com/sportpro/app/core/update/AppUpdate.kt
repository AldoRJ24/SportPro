package com.sportpro.app.core.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.sportpro.app.BuildConfig
import com.sportpro.app.MainActivity
import com.sportpro.app.R
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.AppJson
import com.sportpro.app.core.push.Push
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Lo que dice version.json, publicado junto al APK en GitHub (lo genera scripts/publicar-version.ps1). */
@Serializable
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    /** Desde qué versión se puede seguir usando la app: si la instalada es menor, hay que actualizar. */
    val minVersionCode: Int = 0,
    val tag: String,
    val apk: String,
    val sha256: String,
    val size: Long = 0,
    val notes: String = "",
) {
    /** Solo del repositorio del proyecto: ni el nombre ni la etiqueta pueden apuntar a otra parte. */
    val isValid: Boolean
        get() = SAFE.matches(tag) && SAFE.matches(apk) && apk.endsWith(".apk") && Regex("[0-9a-f]{64}").matches(sha256) && versionCode > 0
}

private val SAFE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,80}")

enum class UpdateNeed { NONE, OPTIONAL, REQUIRED }

/** Regla pura (con tests): ¿hace falta actualizar la versión [installed]? */
fun updateNeed(installed: Int, info: UpdateInfo): UpdateNeed = when {
    info.versionCode <= installed -> UpdateNeed.NONE
    installed < info.minVersionCode -> UpdateNeed.REQUIRED
    else -> UpdateNeed.OPTIONAL
}

sealed interface UpdateStep {
    data object Idle : UpdateStep
    data class Downloading(val progress: Float) : UpdateStep
    /** Falta el permiso de Android para instalar desde esta app. */
    data object NeedsPermission : UpdateStep
    data object Installing : UpdateStep
    data class Failed(val message: String) : UpdateStep
}

/**
 * ACTUALIZACIONES DENTRO DE LA APP. Al abrir se lee version.json de la última versión publicada en GitHub;
 * si la instalada es más vieja que la mínima, la app no deja seguir hasta actualizar. El APK se descarga
 * aquí mismo, se comprueba (huella SHA-256, paquete, versión y firma) y lo instala Android.
 *
 * Solo funciona en la versión de publicación: la de Android Studio tiene otra firma y no se puede mezclar.
 */
object AppUpdate {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _info = MutableStateFlow<UpdateInfo?>(null)
    val info: StateFlow<UpdateInfo?> = _info.asStateFlow()
    private val _step = MutableStateFlow<UpdateStep>(UpdateStep.Idle)
    val step: StateFlow<UpdateStep> = _step.asStateFlow()
    private var job: Job? = null
    private var lastCheck = 0L

    val supported: Boolean get() = !BuildConfig.DEBUG

    /** Revisa si hay versión nueva. Al volver a la app, como mucho cada 30 minutos. */
    suspend fun check(force: Boolean = false): UpdateNeed {
        if (!supported) return UpdateNeed.NONE
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < 30 * 60_000) return _info.value?.let { updateNeed(BuildConfig.VERSION_CODE, it) } ?: UpdateNeed.NONE
        val latest = fetch() ?: return UpdateNeed.NONE   // sin internet o GitHub caído: se sigue usando
        lastCheck = now
        val need = updateNeed(BuildConfig.VERSION_CODE, latest)
        _info.value = latest.takeIf { need != UpdateNeed.NONE }
        return need
    }

    internal suspend fun fetch(): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = open("${BuildConfig.UPDATE_BASE}/latest/download/version.json")
            try {
                if (conn.responseCode != 200) return@runCatching null
                // PowerShell puede anteponer una marca de orden de bytes (BOM)
                val text = conn.inputStream.use { it.readBytes() }.decodeToString().removePrefix("﻿")
                AppJson.decodeFromString<UpdateInfo>(text).takeIf { it.isValid }
            } finally {
                conn.disconnect()
            }
        }.onFailure { Log.w("AppUpdate", "No se pudo leer version.json", it) }.getOrNull()
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000
        readTimeout = 25_000
        useCaches = false
    }

    fun start(context: Context) {
        val target = _info.value ?: return
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            try {
                if (!app.packageManager.canRequestPackageInstalls()) {
                    _step.value = UpdateStep.NeedsPermission
                    return@launch
                }
                val file = download(app, target)
                _step.value = UpdateStep.Installing
                withContext(Dispatchers.IO) { install(app, file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                _step.value = UpdateStep.Failed(AppText.get(e.text))
            } catch (e: Exception) {
                _step.value = UpdateStep.Failed(AppText.get(R.string.update_error_download))
            }
        }
    }

    fun reset() {
        if (job?.isActive != true) _step.value = UpdateStep.Idle
    }

    internal fun failed(text: Int) {
        _step.value = UpdateStep.Failed(AppText.get(text))
    }

    private class UpdateException(val text: Int) : Exception()

    /** Descarga a la caché (sigue donde quedó si se cortó) y comprueba que sea exactamente el APK publicado. */
    private suspend fun download(app: Context, target: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(app.cacheDir, "update").apply { mkdirs() }
        val file = File(dir, "${target.sha256}.apk")
        dir.listFiles()?.filter { it != file }?.forEach { it.delete() }
        if (!file.exists() || sha256(file) != target.sha256) {
            if (target.size > 0 && file.length() >= target.size) file.delete()
            _step.value = UpdateStep.Downloading(0f)
            var have = file.takeIf { it.exists() }?.length() ?: 0L
            val conn = open("${BuildConfig.UPDATE_BASE}/download/${target.tag}/${target.apk}")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            try {
                val code = conn.responseCode
                if (code != 200 && code != 206) throw UpdateException(R.string.update_error_download)
                if (code == 200) have = 0L   // el servidor manda el archivo completo
                val total = if (target.size > 0) target.size else have + conn.contentLengthLong
                java.io.FileOutputStream(file, have > 0).use { out ->
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            have += n
                            if (total > 0) _step.value = UpdateStep.Downloading((have.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        if (sha256(file) != target.sha256 || !sameApp(app, file, target)) {
            file.delete()
            throw UpdateException(R.string.update_error_corrupt)
        }
        file
    }

    /** Mismo paquete, versión esperada y la misma firma que la app instalada. (Android lo vuelve a comprobar.) */
    private fun sameApp(app: Context, file: File, target: UpdateInfo): Boolean {
        val pm = app.packageManager
        val flag = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(file.path, flag) ?: return false
        val mine = pm.getPackageInfo(app.packageName, flag)
        fun certs(info: android.content.pm.PackageInfo) = info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        return archive.packageName == app.packageName && archive.longVersionCode == target.versionCode.toLong() &&
            certs(mine).isNotEmpty() && certs(archive) == certs(mine)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        // Restos de intentos anteriores
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            // Desde la segunda actualización, Android 12+ la instala sin preguntar
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("sportpro", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out, 256 * 1024) }
                session.fsync(out)
            }
            val result = PendingIntent.getBroadcast(
                app, id, Intent(app, InstallResultReceiver::class.java).setPackage(app.packageName),
                // Mutable: Android agrega aquí el resultado. El destino es fijo (componente propio)
                PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
            )
            session.commit(result.intentSender)
        }
    }

    // ---------- Aviso con la app cerrada ----------

    private const val CHANNEL = "updates"
    private const val NOTE = "update"
    private const val PREFS = "sportpro_update"

    fun install(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, AppText.get(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (!supported) return
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(UpdateCheckJob.ID) == null) {
            jobs.schedule(
                JobInfo.Builder(UpdateCheckJob.ID, ComponentName(context, UpdateCheckJob::class.java))
                    .setPeriodic(12 * 60 * 60_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build(),
            )
        }
    }

    /** Una sola notificación por versión. */
    internal suspend fun notifyIfNew(context: Context) {
        val latest = fetch() ?: return
        if (updateNeed(BuildConfig.VERSION_CODE, latest) == UpdateNeed.NONE || !Push.permitted(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt("notified", 0) >= latest.versionCode) return
        prefs.edit().putInt("notified", latest.versionCode).apply()
        post(context, AppText.get(R.string.update_note_title, latest.versionName), latest.notes.ifBlank { AppText.get(R.string.update_note_body) })
    }

    internal fun post(context: Context, title: String, body: String) {
        if (!Push.permitted(context)) return
        val open = PendingIntent.getActivity(
            context, 41, Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(
            NOTE, 8,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF1D4ED8.toInt())
                .setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true).setContentIntent(open).build(),
        )
    }
}

/** Resultado de la instalación. Si Android pide confirmación, se muestra su ventana. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                ask?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit   // la app se cierra y se reemplaza
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdate.reset().also { AppUpdate.failed(R.string.update_error_cancelled) }
            PackageInstaller.STATUS_FAILURE_STORAGE -> AppUpdate.failed(R.string.update_error_space)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> AppUpdate.failed(R.string.update_error_conflict)
            else -> AppUpdate.failed(R.string.update_error_install)
        }
    }
}

/** Tras actualizarse, la app queda cerrada: este aviso la vuelve a abrir. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching { File(context.cacheDir, "update").deleteRecursively() }
        AppUpdate.post(context, AppText.get(R.string.update_done_title, BuildConfig.VERSION_NAME), AppText.get(R.string.update_done_body))
    }
}

/** Revisión periódica (unas dos veces al día, cuando Android lo decide) con la app cerrada. */
class UpdateCheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            runCatching { AppUpdate.notifyIfNew(this@UpdateCheckJob) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        const val ID = 4021
    }
}
