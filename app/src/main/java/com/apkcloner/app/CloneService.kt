package com.apkcloner.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Android keeps a visible, user-initiated clone running when its activity is backgrounded. */
class CloneService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var working = false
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
        if (working) return START_NOT_STICKY
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        working = true
        val label = intent.getStringExtra("label").orEmpty()
        val details = "APK Cloner ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE}\nApp: ${intent.getStringExtra("package")}\nNombre: $label\nMemoria máxima: ${Runtime.getRuntime().maxMemory() / 1048576} MiB"
        record("$details\nPreparando clonación…")
        mutable.value = Operation(true, label, "Preparando clonación…")
        scope.launch {
            try {
                val entry = AppEntry(intent.getStringExtra("originalLabel").orEmpty(),
                    intent.getStringExtra("package").orEmpty(), "", true, null,
                    intent.getStringExtra("source").orEmpty(), intent.getStringArrayExtra("splits"))
                val library = CloneLibrary(this@CloneService)
                val result = CloneManager.runClone(this@CloneService, entry,
                    intent.getStringExtra("suffix").orEmpty(), label, intent.getBooleanExtra("adaptCode", true)) { stage ->
                    record("$details\nEtapa: $stage")
                    mutable.value = Operation(true, label, stage)
                    notifyIfAllowed(stage, true)
                }
                val item = try { library.add(result.apkFile, result.label, result.packageName, originalPackage = entry.packageName) }
                    finally { result.apkFile.parentFile?.deleteRecursively() }
                // The private APK is committed before export: a failed Downloads copy cannot lose the clone.
                var message = "Clon guardado en Mis APK"
                if (android.os.Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(
                        this@CloneService, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    try {
                        val uri = CloneManager.saveToDownloads(this@CloneService,
                            CloneManager.cloneFileName(item.label, item.id), library.file(item))
                        library.exported(item, uri)
                        message = "Clon listo · Copia guardada en Descargas/APKCloner"
                    } catch (_: Exception) { message = "Clon en Mis APK. Puedes reintentar la copia a Descargas." }
                }
                record("$details\nResultado: $message\nAPK: ${item.size} bytes\nReferencias internas adaptadas: ${result.adaptedStrings}")
                mutable.value = Operation(false, label, message, item)
                finishNotification("$label está listo. Toca para instalar desde Mis APK.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                record("$details\nEtapa: ${mutable.value.stage}\n${e.stackTraceToString()}")
                mutable.value = Operation(false, label, "La clonación no se completó", error = e.message ?: "Error al clonar")
                finishNotification("No se pudo clonar $label. Abre la app para ver el motivo.")
            } finally { stopSelf() }
        }
        return START_NOT_STICKY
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
        if (DashboardPreferences(this).notifications && (android.os.Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(message, active))
        }
    }

    private fun finishNotification(message: String) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifyIfAllowed(message, false)
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    data class Operation(val busy: Boolean = false, val label: String = "", val stage: String = "",
                         val completed: SavedApk? = null, val error: String? = null)

    companion object {
        private const val CHANNEL = "cloning"
        private const val NOTIFICATION = 17
        private val mutable = MutableStateFlow(Operation())
        val state = mutable.asStateFlow()
        fun acknowledge() { mutable.value = mutable.value.copy(completed = null, error = null) }
        fun start(context: Context, entry: AppEntry, suffix: String, label: String, adaptCode: Boolean = true) {
            ContextCompat.startForegroundService(context, Intent(context, CloneService::class.java)
                .putExtra("originalLabel", entry.appName).putExtra("package", entry.packageName)
                .putExtra("source", entry.sourceDir).putExtra("splits", entry.splitDirs)
                .putExtra("suffix", suffix).putExtra("label", label).putExtra("adaptCode", adaptCode))
        }
    }
}
