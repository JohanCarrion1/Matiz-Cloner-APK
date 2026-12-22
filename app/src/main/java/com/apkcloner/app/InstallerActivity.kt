package com.apkcloner.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.apkcloner.app.databinding.ActivityInstallerBinding
import kotlinx.coroutines.*
import java.io.File

/** Keeps a visible installation screen alive until Android reports the actual result. */
class InstallerActivity : AppCompatActivity() {
    private lateinit var binding: ActivityInstallerBinding
    private lateinit var apk: File
    private var expectedPackage = ""
    private var beforeUpdate: Long? = null
    private var sessionMode = false
    private var terminal = false
    private var waitingExternal = false
    private var leftForInstaller = false
    private var checking: Job? = null

    private val confirmation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        waitingExternal = false
        leftForInstaller = false
        if (terminal) return@registerForActivityResult
        record("Regreso del instalador: result=${result.resultCode}, detalle=${result.data?.getIntExtra("android.intent.extra.INSTALL_RESULT", 0)}")
        if (sessionMode) {
            // Session completion is asynchronous; its explicit callback contains the authoritative error.
            checkInstalled(60, null)
        } else checkInstalled(if (result.resultCode == Activity.RESULT_OK) 20 else 4,
            result.data?.getIntExtra("android.intent.extra.INSTALL_RESULT", 0) ?: 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInstallerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        apk = File(savedInstanceState?.getString("apkPath") ?: intent.getStringExtra("apkPath").orEmpty())
        expectedPackage = savedInstanceState?.getString("expectedPackage") ?: intent.getStringExtra("expectedPackage").orEmpty()
        beforeUpdate = savedInstanceState?.takeIf { it.containsKey("beforeUpdate") }?.getLong("beforeUpdate")
        sessionMode = savedInstanceState?.getBoolean("sessionMode") ?: false
        terminal = savedInstanceState?.getBoolean("terminal") ?: false
        waitingExternal = savedInstanceState?.getBoolean("waitingExternal") ?: false
        leftForInstaller = savedInstanceState?.getBoolean("leftForInstaller") ?: false
        binding.installName.text = expectedPackage
        binding.installClose.setOnClickListener { finish() }
        binding.installOpen.setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage(expectedPackage)
            if (launch != null) runCatching { startActivity(launch); finish() }
                .onFailure { binding.installDetail.text = "No se pudo abrir la aplicación: ${it.message}" }
        }
        binding.installAlternative.setOnClickListener { startSession() }
        lifecycleScope.launch {
            try {
                val label = withContext(Dispatchers.IO) {
                    val info = packageManager.getPackageArchiveInfo(apk.path, 0)?.applicationInfo
                        ?: error("El APK no se puede leer. Vuelve a crearlo o importarlo.")
                    info.sourceDir = apk.path
                    info.publicSourceDir = apk.path
                    packageManager.getApplicationLabel(info).toString()
                }
                binding.installName.text = label
                AppIcons.archive(applicationContext, apk)?.let { binding.installIcon.setImageDrawable(it) }
                when {
                    terminal && savedInstanceState?.getBoolean("terminal") != true -> Unit
                    intent.hasExtra(PackageInstaller.EXTRA_STATUS) -> handleSession(intent)
                    savedInstanceState == null -> if (intent.getBooleanExtra("alternative", false)) startSession() else startSystemInstaller()
                    terminal -> showResult(savedInstanceState.getBoolean("success"), savedInstanceState.getString("detail").orEmpty())
                    else -> progress("Instalación en curso…", "Android está comprobando el APK.")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e.message ?: "No se pudo abrir el APK") }
        }
    }

    override fun onPause() {
        if (waitingExternal) leftForInstaller = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // Some OEM installers finish without returning an Activity result. Never leave the user waiting silently.
        if (waitingExternal && leftForInstaller && !terminal && checking?.isActive != true) {
            waitingExternal = false
            leftForInstaller = false
            checkInstalled(60, null)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(PackageInstaller.EXTRA_STATUS)) handleSession(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("apkPath", apk.absolutePath)
        outState.putString("expectedPackage", expectedPackage)
        beforeUpdate?.let { outState.putLong("beforeUpdate", it) }
        outState.putBoolean("sessionMode", sessionMode)
        outState.putBoolean("terminal", terminal)
        outState.putBoolean("waitingExternal", waitingExternal)
        outState.putBoolean("leftForInstaller", leftForInstaller)
        outState.putBoolean("success", binding.installOpen.visibility == View.VISIBLE)
        outState.putString("detail", binding.installDetail.text.toString())
    }

    private fun startSystemInstaller() {
        checking?.cancel()
        terminal = false
        sessionMode = false
        progress("Preparando instalación…", "Android te pedirá confirmar la instalación.")
        lifecycleScope.launch {
            try {
                val request = withContext(Dispatchers.IO) {
                    val manager = InstallManager(this@InstallerActivity)
                    manager.validate(apk, expectedPackage)
                    beforeUpdate = installedUpdate()
                    manager.systemIntent(apk)
                }
                record("Instalador del sistema · paquete=$expectedPackage · tamaño=${apk.length()}", reset = true)
                progress("Esperando confirmación…", "Pulsa Instalar en la ventana de Android. El resultado aparecerá aquí.")
                waitingExternal = true
                confirmation.launch(request)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e.message ?: "No se pudo abrir el instalador del sistema") }
        }
    }

    private fun startSession() {
        checking?.cancel()
        terminal = false
        sessionMode = true
        progress("Preparando instalación alternativa…", "Copiando el APK al instalador de Android.")
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    beforeUpdate = installedUpdate()
                    InstallManager(this@InstallerActivity).validate(apk, expectedPackage)
                    InstallManager(this@InstallerActivity).installSession(apk, expectedPackage)
                }
                if (!terminal) progress("Instalación en curso…", "Confirma la instalación en Android. Puedes esperar aquí el resultado.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e.message ?: "No se pudo iniciar la instalación alternativa") }
        }
    }

    private fun handleSession(result: Intent) {
        sessionMode = true
        val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val reason = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        record("Sesión: status=$status · $reason")
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val request = result.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (request == null) fail("Android no proporcionó la confirmación de instalación.")
            else {
                progress("Esperando confirmación…", "Pulsa Instalar en la ventana de Android.")
                waitingExternal = true
                runCatching { confirmation.launch(request) }.onFailure { fail("No se pudo abrir la confirmación: ${it.message}") }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) checkInstalled(20, null)
        else fail(when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalación cancelada. El APK sigue en Mis APK."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android bloqueó la instalación. Revisa las restricciones del dispositivo."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Conflicto con otra instalación, permiso o proveedor."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "No hay espacio suficiente para instalar esta aplicación."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "El APK no es compatible con este dispositivo."
            PackageInstaller.STATUS_FAILURE_INVALID -> "Android rechazó el archivo o su firma."
            else -> "Android no pudo instalar la aplicación."
        } + if (reason.isNotBlank()) "\n\nDetalle de Android: $reason" else "")
    }

    private fun installedUpdate(): Long? = runCatching { packageManager.getPackageInfo(expectedPackage, 0).lastUpdateTime }.getOrNull()

    private fun checkInstalled(attempts: Int, failureCode: Int?) {
        checking?.cancel()
        checking = lifecycleScope.launch {
            progress("Comprobando instalación…", "Esperando la confirmación de Android.")
            repeat(attempts) {
                val update = withContext(Dispatchers.IO) { installedUpdate() }
                if (update != null && (beforeUpdate == null || update != beforeUpdate)) {
                    showResult(true, "La aplicación está instalada y lista para usar.")
                    return@launch
                }
                delay(250)
            }
            if (!terminal) fail(if (failureCode == null) "Android todavía no confirmó la instalación. Puedes reintentar con la vía alternativa."
                else "La instalación no se completó. El APK sigue en Mis APK." +
                    if (failureCode != 0) "\nCódigo de Android: $failureCode" else "\nPuedes reintentar con la instalación alternativa.")
        }
    }

    private fun progress(stage: String, detail: String) {
        binding.installStage.text = stage
        binding.installDetail.text = detail
        binding.installProgress.visibility = View.VISIBLE
        binding.installOpen.visibility = View.GONE
        binding.installAlternative.visibility = View.GONE
    }

    private fun fail(message: String) { showResult(false, message) }

    private fun showResult(success: Boolean, message: String) {
        terminal = true
        waitingExternal = false
        leftForInstaller = false
        binding.installProgress.visibility = View.GONE
        binding.installStage.text = if (success) "Aplicación instalada" else "No se pudo completar la instalación"
        binding.installDetail.text = message
        binding.installOpen.visibility = if (success) View.VISIBLE else View.GONE
        binding.installOpen.isEnabled = success && packageManager.getLaunchIntentForPackage(expectedPackage) != null
        binding.installAlternative.visibility = if (success) View.GONE else View.VISIBLE
        binding.installClose.text = "Cerrar"
        getSharedPreferences("install", MODE_PRIVATE).edit().putString("message", binding.installStage.text.toString()).apply()
        record("Resultado: success=$success · $message")
    }

    private fun record(message: String, reset: Boolean = false) {
        android.util.Log.i("ApkClonerInstall", message)
        runCatching {
            val file = File(filesDir, "last-install.txt")
            if (reset) file.writeText("APK Cloner ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE}\n")
            file.appendText("$message\n")
        }
    }
}
