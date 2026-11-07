package com.apkcloner.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class InstallManager(private val activity: AppCompatActivity) {

    fun canInstall(): Boolean = activity.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission() {
        val intent = Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${activity.packageName}")
        )
        activity.startActivity(intent)
    }

    fun install(apkFile: File, packageName: String) {
        if (!apkFile.exists()) {
            throw IllegalArgumentException("El archivo APK no existe: ${apkFile.absolutePath}")
        }
        if (apkFile.length() == 0L) {
            throw IllegalArgumentException("El archivo APK está vacío")
        }
        
        try {
            val installer = activity.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("clone", 0, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                
                val intent = Intent(activity, InstallResultReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                }
                val flags = if (Build.VERSION.SDK_INT >= 31) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pending = PendingIntent.getBroadcast(activity, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            throw RuntimeException("Error al instalar el APK: ${e.message}", e)
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.apkcloner.app.INSTALL_RESULT"
    }
}

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "✓ App clonada instalada correctamente", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Error desconocido"
                Toast.makeText(context, "✗ Fallo al instalar: $msg", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Toast.makeText(context, "Instalación cancelada por el usuario", Toast.LENGTH_SHORT).show()
            }
            PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                Toast.makeText(context, "Instalación bloqueada: la app ya está instalada", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                Toast.makeText(context, "APK incompatible con este dispositivo", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_INVALID -> {
                Toast.makeText(context, "APK inválido o corrupto", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                Toast.makeText(context, "No hay suficiente espacio de almacenamiento", Toast.LENGTH_LONG).show()
            }
            else -> {
                Toast.makeText(context, "Error desconocido en la instalación", Toast.LENGTH_LONG).show()
            }
        }
    }
}
