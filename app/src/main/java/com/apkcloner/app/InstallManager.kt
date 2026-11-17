package com.apkcloner.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class InstallManager(private val context: Context) {
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun install(apkFile: File, packageName: String, alternative: Boolean = false) {
        require(apkFile.isFile && apkFile.length() > 0) { "El APK ya no está disponible. Vuelve a importarlo." }
        context.startActivity(Intent(context, InstallerActivity::class.java)
            .putExtra("apkPath", apkFile.absolutePath).putExtra("expectedPackage", packageName)
            .putExtra("alternative", alternative)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun validate(apkFile: File, packageName: String) {
        require(apkFile.isFile && apkFile.length() > 0) { "El APK ya no está disponible. Vuelve a importarlo." }
        val info = context.packageManager.getPackageArchiveInfo(apkFile.path,
            android.content.pm.PackageManager.GET_PROVIDERS or android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_SIGNATURES)
            ?: error("Android no puede leer este APK. Vuelve a crearlo o importarlo.")
        require(info.packageName == packageName) { "El archivo no corresponde a la aplicación seleccionada." }
        check(canInstall()) { "Activa el permiso para instalar aplicaciones" }
        val installed = runCatching { context.packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNATURES) }.getOrNull()
        if (installed != null) {
            check(SigningIdentity.fingerprints(info) == SigningIdentity.fingerprints(installed)) {
                "La firma del APK no coincide con la instalada. Android no permite actualizarla con otra clave. Certificado del APK: ${SigningIdentity.fingerprints(info).joinToString()}. Instalado: ${SigningIdentity.fingerprints(installed).joinToString()}."
            }
        }
        val abis = ApkInspector.nativeAbis(apkFile)
        check(abis.isEmpty() || abis.any { it in android.os.Build.SUPPORTED_ABIS }) {
            "El APK contiene bibliotecas ${abis.joinToString()}, incompatibles con este teléfono (${android.os.Build.SUPPORTED_ABIS.joinToString()})."
        }
        for (provider in info.providers.orEmpty()) {
            for (authority in provider.authority.orEmpty().split(';').filter { it.isNotBlank() }) {
                val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
                check(owner == null || owner == packageName) {
                    "Este APK comparte el proveedor $authority con $owner. Vuelve a crear el clon con APK Cloner ${BuildConfig.VERSION_NAME} para asignarle identificadores propios."
                }
            }
        }
        for (permission in info.permissions.orEmpty()) {
            val owner = runCatching { context.packageManager.getPermissionInfo(permission.name, 0).packageName }.getOrNull()
            check(owner == null || owner == packageName) {
                "Este APK declara el permiso ${permission.name}, que pertenece a $owner. Vuelve a crear el clon con esta versión."
            }
        }
    }

    @Suppress("DEPRECATION")
    fun systemIntent(apkFile: File): Intent {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.apkfiles", apkFile)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .apply { clipData = android.content.ClipData.newRawUri("APK", uri) }
    }

    /** Alternative session-based installation, with the same visible result screen. Called on IO. */
    fun installSession(apkFile: File, packageName: String) {
        require(apkFile.isFile && apkFile.length() > 0) { "El APK ya no está disponible. Vuelve a importarlo." }
        check(canInstall()) { "Activa el permiso para instalar aplicaciones" }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                    apkFile.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Activity callback can present the system confirmation without a background receiver launch.
                val intent = Intent(context, InstallerActivity::class.java).apply {
                    action = "com.apkcloner.app.INSTALL_RESULT"
                    putExtra("apkPath", apkFile.absolutePath)
                    putExtra("expectedPackage", packageName)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getActivity(context, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }
}

class InstallResultActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(result: Intent) {
        val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirmation = result.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            try {
                if (confirmation != null) startActivity(confirmation)
                else report("No se pudo abrir la confirmación de instalación")
            } catch (_: Exception) { report("No se pudo abrir el instalador del sistema") }
        } else {
            report(when (status) {
                PackageInstaller.STATUS_SUCCESS -> "Aplicación instalada. Ya puedes abrirla desde Mis APK."
                PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalación cancelada. El APK sigue en tu biblioteca."
                PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android bloqueó la instalación. Revisa los permisos o restricciones del dispositivo."
                PackageInstaller.STATUS_FAILURE_CONFLICT -> "Hay una instalación con una firma diferente. No se puede actualizar con este APK."
                PackageInstaller.STATUS_FAILURE_STORAGE -> "No hay espacio suficiente para instalar."
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Este APK no es compatible con tu dispositivo."
                PackageInstaller.STATUS_FAILURE_INVALID -> "Android rechazó el APK: archivo o firma no válidos."
                else -> "No se pudo instalar: ${result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error del sistema"}"
            })
        }
        finish()
    }

    private fun report(message: String) {
        getSharedPreferences("install", MODE_PRIVATE).edit().putString("message", message).apply()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
