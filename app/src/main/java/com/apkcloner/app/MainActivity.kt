package com.apkcloner.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: AppListAdapter
    private lateinit var installManager: InstallManager
    private val allApps = mutableListOf<AppEntry>()
    private var extractJob: Job? = null
    private var cloneJob: Job? = null
    private var pendingAfterPermission: (() -> Unit)? = null

    private val storagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingAfterPermission
            pendingAfterPermission = null
            if (granted) {
                action?.invoke()
            } else {
                showStatus("Permiso de almacenamiento denegado")
            }
        }

    private val installPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
            val pending = pendingInstall
            pendingInstall = null
            if (pending != null && installManager.canInstall()) {
                doInstall(pending.first, pending.second)
            } else if (pending != null) {
                showStatus("Permiso de instalación denegado")
            }
        }

    private var pendingInstall: Pair<File, String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        installManager = InstallManager(this)

        adapter = AppListAdapter { entry ->
            if (extractJob?.isActive != true && cloneJob?.isActive != true) {
                showCloneDialog(entry)
            }
        }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.search.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    filter(s?.toString().orEmpty())
                }
            }
        )

        binding.btnExtractAll.setOnClickListener { onExtractAllClick() }

        loadApps()
    }

    private fun loadApps() {
        lifecycleScope.launch {
            binding.progress.visibility = View.VISIBLE
            val apps = withContext(Dispatchers.Default) { queryInstalledApps() }
            allApps.clear()
            allApps.addAll(apps)
            filter(binding.search.text.toString())
            binding.progress.visibility = View.GONE
            showStatus("${apps.size} aplicaciones instaladas")
        }
    }

    private fun queryInstalledApps(): List<AppEntry> {
        val pm = packageManager
        @Suppress("DEPRECATION")
        val packages = pm.getInstalledPackages(0)
        return packages.mapNotNull { pi ->
            val appInfo = pi.applicationInfo ?: return@mapNotNull null
            val sourceDir = appInfo.sourceDir ?: return@mapNotNull null
            AppEntry(
                appName = pm.getApplicationLabel(appInfo).toString(),
                packageName = pi.packageName,
                versionName = pi.versionName ?: "?",
                isUserApp = pm.getLaunchIntentForPackage(pi.packageName) != null ||
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0,
                icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull(),
                sourceDir = sourceDir,
                splitDirs = appInfo.splitSourceDirs
            )
        }.sortedWith(
            compareByDescending<AppEntry> { it.isUserApp }
                .thenBy { it.appName.lowercase() }
        )
    }

    private fun filter(query: String) {
        val q = query.trim().lowercase()
        val list = if (q.isEmpty()) allApps else allApps.filter {
            it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
        adapter.submitList(list)
        binding.emptyText.visibility = if (list.isEmpty() && allApps.isNotEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun showCloneDialog(entry: AppEntry) {
        val view = layoutInflater.inflate(R.layout.dialog_clone, null)
        val suffixInput = view.findViewById<TextInputEditText>(R.id.suffixInput)
        val preview = view.findViewById<TextView>(R.id.previewPackage)
        suffixInput.setText(CloneManager.uniqueSuffix(this, entry.packageName))

        fun updatePreview() {
            val suffix = suffixInput.text?.toString().orEmpty()
            preview.text = "Nuevo paquete: ${entry.packageName}$suffix"
        }

        suffixInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updatePreview()
                suffixInput.error = null
            }
        })
        updatePreview()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Clonar ${entry.appName}")
            .setView(view)
            .setPositiveButton("Clonar", null)
            .setNegativeButton(getString(R.string.cancel), null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val suffix = suffixInput.text?.toString()?.trim().orEmpty()
                if (!ClonePipeline.SUFFIX_REGEX.matches(suffix)) {
                    suffixInput.error = "Formato inválido (ej. .clone, .miapp2)"
                    return@setOnClickListener
                }
                dialog.dismiss()
                requestClone(entry, suffix)
            }
        }
        dialog.show()
    }

    private fun requestClone(entry: AppEntry, suffix: String) {
        if (needsStoragePermission()) {
            pendingAfterPermission = { startClone(entry, suffix) }
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        startClone(entry, suffix)
    }

    private fun startClone(entry: AppEntry, suffix: String) {
        showStatus("Clonando ${entry.appName}…")
        setBusy(true)
        cloneJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    CloneManager.runClone(applicationContext, entry, suffix) { step ->
                        runOnUiThread { showStatus(step) }
                    }
                }
                
                if (!result.apkFile.exists() || result.apkFile.length() == 0L) {
                    throw Exception("El archivo APK generado no es válido")
                }
                
                showStatus("Guardando ${result.packageName} en Descargas…")
                val savedPath = withContext(Dispatchers.IO) {
                    CloneManager.saveToDownloads(
                        applicationContext,
                        CloneManager.cloneFileName(entry.appName),
                        result.apkFile
                    )
                }
                showStatus("Clon listo: $savedPath")
                showCloneDoneDialog(result, savedPath)
            } catch (e: kotlinx.coroutines.CancellationException) {
                showStatus("Clonación cancelada")
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                showStatus("Error: $message")
                runOnUiThread {
                    Snackbar.make(binding.root, "Error al clonar: $message", Snackbar.LENGTH_LONG)
                        .setAction("Detalles") {
                            showErrorDetails(e)
                        }
                        .show()
                }
            } finally {
                setBusy(false)
            }
        }
    }

    private fun showErrorDetails(e: Exception) {
        val stackTrace = e.stackTraceToString()
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Detalles del error")
            .setMessage("${e.javaClass.simpleName}: ${e.message}\n\n$stackTrace")
            .setPositiveButton("OK", null)
            .create()
        dialog.show()
    }

    private fun showCloneDoneDialog(result: ClonePipeline.Result, savedPath: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clon creado")
            .setMessage(
                "Paquete: ${result.packageName}\n" +
                    "Nombre: ${result.label}\n" +
                    "Guardado en: $savedPath\n\n" +
                    "Se instalará junto a la app original."
            )
            .setPositiveButton(getString(R.string.install)) { _, _ ->
                if (installManager.canInstall()) {
                    doInstall(result.apkFile, result.packageName)
                } else {
                    pendingInstall = File(result.apkFile.path) to result.packageName
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                    installPermission.launch(intent)
                }
            }
            .setNegativeButton(getString(R.string.close), null)
            .show()
    }

    private fun doInstall(apkFile: File, packageName: String) {
        try {
            installManager.install(apkFile, packageName)
        } catch (e: Exception) {
            showStatus("No se pudo iniciar la instalación: ${e.message}")
        }
    }

    private fun needsStoragePermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= 29) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
    }
    
    private fun needsInstallPermission(): Boolean =
        !installManager.canInstall()

    private fun onExtractAllClick() {
        if (extractJob?.isActive == true) {
            extractJob?.cancel()
            return
        }
        if (cloneJob?.isActive == true) return
        val userApps = allApps.filter { it.isUserApp }
        if (userApps.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Extraer todas")
            .setMessage(
                "Se copiarán los APK de ${userApps.size} aplicaciones a " +
                    "Download/${ApkExtractor.OUTPUT_DIR}.\n\nEsto puede ocupar varios GB y tardar un rato."
            )
            .setPositiveButton("Extraer") { _, _ ->
                if (needsStoragePermission()) {
                    pendingAfterPermission = { startExtraction(userApps, cancelable = true) }
                    storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    startExtraction(userApps, cancelable = true)
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun startExtraction(entries: List<AppEntry>, cancelable: Boolean) {
        if (entries.size == 1) {
            showStatus("Extrayendo ${entries[0].appName}...")
        }
        setExtractingUi(true, cancelable)
        extractJob = lifecycleScope.launch {
            try {
                val (ok, fail) = withContext(Dispatchers.IO) {
                    ApkExtractor.extractMultiple(applicationContext, entries,
                        onProgress = { p ->
                            runOnUiThread { showStatus("Extrayendo $p") }
                        },
                        isCancelled = { !isActive }
                    )
                }
                val message = if (entries.size == 1) {
                    if (fail == 0) "Extracción completada" else "Extracción fallida"
                } else {
                    "Extraídas: $ok, fallidas: $fail"
                }
                showStatus(message)
                Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG)
                    .setAction("OK") {}
                    .show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                showStatus("Extracción cancelada")
                throw e
            } finally {
                setExtractingUi(false, cancelable = false)
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.progress.visibility = if (busy) View.VISIBLE else View.GONE
        binding.btnExtractAll.isEnabled = !busy
    }

    private fun setExtractingUi(extracting: Boolean, cancelable: Boolean) {
        binding.progress.visibility = if (extracting) View.VISIBLE else View.GONE
        binding.btnExtractAll.isEnabled = !extracting || cancelable
        binding.btnExtractAll.text =
            if (extracting && cancelable) getString(R.string.cancel) else getString(R.string.extract_all)
    }

    private fun showStatus(text: String) {
        binding.statusText.text = text
    }
}
