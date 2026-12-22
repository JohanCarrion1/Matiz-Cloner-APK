package com.apkcloner.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android keeps a visible, user-initiated clone running when its activity is backgrounded. */
class CloneService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var working = false
    private var lastStartId = 0
    private val report by lazy { File(filesDir, "last-clone.txt") }

    private fun record(message: String) { runCatching { report.writeText(message) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Clonación de aplicaciones", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION, notification("Preparando clonación…", true))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (working) return START_NOT_STICKY
        if (intent == null) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        working = true
        val control = CloneControl()
        active.set(control)
        val label = intent.getStringExtra("label").orEmpty()
        val entry = AppEntry(intent.getStringExtra("originalLabel").orEmpty(),
            intent.getStringExtra("package").orEmpty(), intent.getStringExtra("version").orEmpty(),
            true, null, intent.getStringExtra("source").orEmpty(), intent.getStringArrayExtra("splits"),
            size = intent.getLongExtra("size", 0L), minSdk = intent.getIntExtra("minSdk", 0))
        val suffix = intent.getStringExtra("suffix").orEmpty()
        val adaptCode = intent.getBooleanExtra("adaptCode", true)
        val details = "APK Cloner ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}\nApp: ${entry.packageName}\nNombre: $label"
        val progress = CloneProgress(entry.packageName, entry.versionName, entry.size, entry.minSdk, adaptCode)
        mutable.value = Operation(true, label, progress.stage, progress = progress)

        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    control.checkpoint()
                    val library = CloneLibrary(this@CloneService)
                    val outputPackage = entry.packageName + suffix
                    check(library.list().none { it.packageName == outputPackage } &&
                        !CloneManager.isInstalled(this@CloneService, outputPackage)) {
                        "El identificador $outputPackage ya está en uso. Elige otro sufijo."
                    }
                    record("$details\nEtapa: ${progress.stage}")
                    val result = CloneManager.runClone(this@CloneService, entry, suffix, label, adaptCode) { stage ->
                        control.checkpoint()
                        val phase = when (stage) {
                            "Cargando APK(s)…" -> ClonePhase.ANALYZE
                            "Modificando manifiesto…" -> ClonePhase.PREPARE
                            "Escribiendo APK…" -> ClonePhase.MODIFY
                            "Adaptando compatibilidad…" -> ClonePhase.ADAPT
                            else -> ClonePhase.SIGN
                        }
                        updateProgress(phase, stage)
                        record("$details\nEtapa: $stage")
                        notifyIfAllowed(stage, true)
                    }
                    val item = try {
                        control.beginSave()
                        updateProgress(ClonePhase.SAVE, "Guardando en Mis APK…")
                        library.add(result.apkFile, result.label, result.packageName, originalPackage = entry.packageName)
                    } finally {
                        result.apkFile.parentFile?.deleteRecursively()
                    }
                    var message = "Clon guardado en Mis APK"
                    if (Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(
                            this@CloneService, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                        try {
                            val uri = CloneManager.saveToDownloads(this@CloneService,
                                CloneManager.cloneFileName(item.label, item.id), library.file(item))
                            library.exported(item, uri)
                            message = "Clon listo · Copia guardada en Descargas/APKCloner"
                        } catch (_: Exception) {
                            message = "Clon en Mis APK. Puedes reintentar la copia a Descargas."
                        }
                    }
                    record("$details\nResultado: $message\nAPK: ${item.size} bytes\nReferencias internas adaptadas: ${result.adaptedStrings}")
                    Operation(label = label, stage = message, completed = item)
                } catch (_: CloneStoppedException) {
                    record("$details\nResultado: Clonación cancelada")
                    Operation(label = label, stage = "Clonación cancelada")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    record("$details\nEtapa: ${mutable.value.stage}\n${e.stackTraceToString()}")
                    Operation(label = label, stage = "La clonación no se completó", error = e.message ?: "Error al clonar")
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (outcome.completed != null) notifyIfAllowed("$label está listo. Toca para instalar desde Mis APK.", false)
            if (outcome.error != null) notifyIfAllowed("No se pudo clonar $label. Abre la app para ver el motivo.", false)
            working = false
            active.compareAndSet(control, null)
            // Release the started service before exposing the idle state to the next request.
            stopSelfResult(lastStartId)
            mutable.value = outcome
        }
        return START_NOT_STICKY
    }

    private fun updateProgress(phase: ClonePhase, stage: String) {
        mutable.update { value ->
            value.copy(stage = stage, progress = value.progress?.next(phase, stage))
        }
    }

    private fun notification(message: String, active: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_clone)
            .setContentTitle(if (active) "Clonando app" else "APK Cloner")
            .setContentText(message).setContentIntent(open).setOngoing(active)
            .setOnlyAlertOnce(true).apply { if (active) setProgress(0, 0, true) else setAutoCancel(true) }.build()
    }

    private fun notifyIfAllowed(message: String, active: Boolean) {
        if (DashboardPreferences(this).notifications && (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(message, active))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (working) {
            active.getAndSet(null)?.cancel()
            mutable.value = Operation(stage = "Clonación interrumpida")
        }
        super.onDestroy()
    }

    data class Operation(
        val busy: Boolean = false,
        val label: String = "",
        val stage: String = "",
        val completed: SavedApk? = null,
        val error: String? = null,
        val progress: CloneProgress? = null
    )

    private class CloneStoppedException : CancellationException()

    private class CloneControl {
        private enum class State { RUNNING, CANCELLING, SAVING }
        private val state = AtomicReference(State.RUNNING)
        fun cancel() = state.compareAndSet(State.RUNNING, State.CANCELLING)
        fun checkpoint() { if (state.get() == State.CANCELLING) throw CloneStoppedException() }
        fun beginSave() { if (!state.compareAndSet(State.RUNNING, State.SAVING)) throw CloneStoppedException() }
    }

    companion object {
        private const val CHANNEL = "cloning"
        private const val NOTIFICATION = 17
        private val active = AtomicReference<CloneControl?>()
        private val mutable = MutableStateFlow(Operation())
        val state = mutable.asStateFlow()

        fun acknowledge() {
            mutable.update { if (it.busy) it else it.copy(stage = "", completed = null, error = null) }
        }

        fun cancel() {
            if (active.get()?.cancel() == true) mutable.update {
                it.copy(progress = it.progress?.copy(cancelling = true))
            }
        }

        fun start(context: Context, entry: AppEntry, suffix: String, label: String, adaptCode: Boolean = true) {
            ContextCompat.startForegroundService(context, Intent(context, CloneService::class.java)
                .putExtra("originalLabel", entry.appName).putExtra("package", entry.packageName)
                .putExtra("source", entry.sourceDir).putExtra("splits", entry.splitDirs)
                .putExtra("version", entry.versionName).putExtra("size", entry.size).putExtra("minSdk", entry.minSdk)
                .putExtra("suffix", suffix).putExtra("label", label).putExtra("adaptCode", adaptCode))
        }
    }
}
