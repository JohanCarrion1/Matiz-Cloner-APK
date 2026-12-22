package com.apkcloner.app

import android.Manifest
import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun isUserApplication(flags: Int): Boolean =
    flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    val library = CloneLibrary(context)
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    var query = ""
    var librarySelected = false
    var showSystem = false
    var pendingInstallId: String? = null
    var pendingExportId: String? = null

    init {
        refresh()
        viewModelScope.launch {
            CloneService.state.collect { operation ->
                if (operation.stage.isNotEmpty()) {
                    val items = withContext(Dispatchers.IO) { runCatching { library.list() }.getOrDefault(state.value.apks) }
                    mutable.update { it.copy(busy = operation.busy, cloning = operation.busy,
                        cloneLabel = operation.label, apks = items, status = operation.stage,
                        completed = operation.completed, error = operation.error) }
                }
            }
        }
    }

    private var refreshJob: kotlinx.coroutines.Job? = null
    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { library.list() }
                mutable.update { it.copy(apks = items) }
                val apps = withContext(Dispatchers.IO) {
                    val pm = context.packageManager
                    pm.getInstalledPackages(0).mapNotNull { pi ->
                        val info = pi.applicationInfo ?: return@mapNotNull null
                        if (pi.packageName == context.packageName) return@mapNotNull null
                        AppEntry(pm.getApplicationLabel(info).toString(), pi.packageName,
                            pi.versionName ?: "", isUserApplication(info.flags),
                            null, info.sourceDir, info.splitSourceDirs)
                    }.sortedBy { it.appName.lowercase() }
                }
                mutable.update { it.copy(apps = apps, loading = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mutable.update { it.copy(loading = false, error = e.message ?: "No se pudo cargar la biblioteca") }
            }
        }
    }

    fun nextSuffix(entry: AppEntry) = CloneManager.uniqueSuffix(context, entry.packageName,
        state.value.apks.map { it.packageName }.toSet())

    fun packageTaken(name: String) = CloneManager.isInstalled(context, name) || state.value.apks.any { it.packageName == name }

    fun clone(entry: AppEntry, suffix: String, label: String, adaptCode: Boolean = true) {
        if (state.value.busy) return
        if (packageTaken(entry.packageName + suffix)) {
            mutable.update { it.copy(error = "Este identificador ya existe. Elige otro sufijo.") }
            return
        }
        mutable.update { it.copy(busy = true, cloning = true, cloneLabel = label, status = "Preparando clonación…") }
        try { CloneService.start(context, entry, suffix, label, adaptCode) }
        catch (e: Exception) { mutable.update { it.copy(busy = false, cloning = false,
            error = "No se pudo iniciar la clonación: ${e.message}") } }
    }

    fun importApk(uri: Uri) = runTask("Importando APK…") {
        val item = library.import(uri)
        mutable.update { it.copy(apks = library.list(), completed = item, status = "APK añadido a tu biblioteca") }
    }

    fun installById(id: String) = runTask("Abriendo instalador…") {
        val item = library.list().find { it.id == id } ?: error("El APK ya no está en la biblioteca")
        InstallManager(context).install(library.file(item), item.packageName)
        status("Instalador abierto. El resultado aparecerá en la pantalla de instalación.")
    }

    fun install(item: SavedApk) = runTask("Abriendo instalador…") {
        InstallManager(context).install(library.file(item), item.packageName)
        status("Instalador abierto. El resultado aparecerá en la pantalla de instalación.")
    }

    fun export(item: SavedApk) = runTask("Guardando en Descargas…") {
        exportFile(item)
        mutable.update { it.copy(apks = library.list(), status = "Copia guardada en Descargas/APKCloner") }
    }

    private fun exportFile(item: SavedApk) {
        val uri = CloneManager.saveToDownloads(context, CloneManager.cloneFileName(item.label, item.id), library.file(item))
        library.exported(item, uri)
    }

    fun remove(item: SavedApk) = runTask("Quitando de la biblioteca…") {
        library.remove(item)
        mutable.update { it.copy(apks = library.list(), status = "APK retirado de la biblioteca") }
    }

    fun extractAll() = runTask("Extrayendo aplicaciones…") {
        val (ok, fail) = ApkExtractor.extractMultiple(context, state.value.apps.filter { it.isUserApp },
            { status("Extrayendo $it") }, { false })
        status("Copias en Descargas: $ok · Fallidas: $fail")
    }

    fun canExport() = Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(context,
        Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun status(message: String) { mutable.update { it.copy(status = message) } }
    fun clearError() { CloneService.acknowledge(); mutable.update { it.copy(error = null) } }
    fun clearCompleted() { CloneService.acknowledge(); mutable.update { it.copy(completed = null) } }

    private fun runTask(message: String, block: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, status = message, error = null) }
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(error = e.message ?: "No se pudo completar la operación", status = "La operación no se completó") } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
}

data class ScreenState(val apps: List<AppEntry> = emptyList(), val apks: List<SavedApk> = emptyList(),
                       val loading: Boolean = true, val busy: Boolean = false,
                       val cloning: Boolean = false, val cloneLabel: String = "",
                       val status: String = "Elige una app para crear tu clon", val error: String? = null,
                       val completed: SavedApk? = null)
