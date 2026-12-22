package com.apkcloner.app

import android.Manifest
import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val archiveCache = ConcurrentHashMap<String, ArchiveDetails>()
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    var pendingInstallId: String? = null
    private var refreshJob: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            CloneService.state.collect { operation ->
                if (operation.stage.isNotEmpty()) {
                    if (operation.completed != null) withContext(Dispatchers.IO) {
                        try { refreshLibrary() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { /* The completion still offers installation of the saved APK. */ }
                    }
                    mutable.update { it.copy(busy = operation.busy, cloning = operation.busy,
                        cloneLabel = operation.label, cloneProgress = operation.progress, status = operation.stage,
                        completed = operation.completed, error = operation.error) }
                }
            }
        }
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { refreshLibrary() }
                val apps = withContext(Dispatchers.IO) {
                    val pm = context.packageManager
                    pm.getInstalledPackages(0).mapNotNull { pi ->
                        val info = pi.applicationInfo ?: return@mapNotNull null
                        if (pi.packageName == context.packageName) return@mapNotNull null
                        val size = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { File(it).length() }
                        AppEntry(pm.getApplicationLabel(info).toString(), pi.packageName,
                            pi.versionName.orEmpty(), isUserApplication(info.flags), null, info.sourceDir,
                            info.splitSourceDirs, PackageInfoCompat.getLongVersionCode(pi), pi.lastUpdateTime, size, info.minSdkVersion)
                    }.sortedBy { it.appName.lowercase() }
                }
                mutable.update { it.copy(apps = apps, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(loading = false, error = e.message ?: "No se pudo cargar la biblioteca") }
            }
        }
    }

    private fun refreshLibrary() {
        val items = library.list()
        val archives = items.associate { item ->
            item.id to archiveCache.getOrPut(item.id) {
                val info = context.packageManager.getPackageArchiveInfo(library.file(item).path, 0)
                ArchiveDetails(info?.versionName.orEmpty(), info?.let(PackageInfoCompat::getLongVersionCode))
            }
        }
        archiveCache.keys.retainAll(archives.keys)
        mutable.update { it.copy(apks = items, archives = archives) }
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
        refreshLibrary()
        mutable.update { it.copy(completed = item, status = "APK añadido a tu biblioteca") }
    }

    fun export(item: SavedApk) = runTask("Guardando en Descargas…") {
        exportFile(item)
        refreshLibrary()
        status("Copia guardada en Descargas/APKCloner")
    }

    fun exportAll(items: List<SavedApk>) = runTask("Exportando APK…") {
        val saved = items.count { runCatching { exportFile(it) }.isSuccess }
        refreshLibrary()
        status("Copias en Descargas: $saved de ${items.size}")
    }

    private fun exportFile(item: SavedApk) {
        val uri = CloneManager.saveToDownloads(context, CloneManager.cloneFileName(item.label, item.id), library.file(item))
        library.exported(item, uri)
    }

    fun remove(item: SavedApk) = removeAll(listOf(item))

    fun removeAll(items: List<SavedApk>) = runTask("Quitando APK…") {
        library.removeAll(items)
        refreshLibrary()
        status("Se quitaron ${items.size} APK de la biblioteca")
    }

    fun rename(item: SavedApk, label: String) = runTask("Guardando nombre…") {
        library.rename(item, label)
        refreshLibrary()
        status("Nombre guardado en Mis clones")
    }

    fun cleanCache() = runTask("Limpiando caché…") {
        val files = context.cacheDir.listFiles().orEmpty()
        val removed = files.count { it.deleteRecursively() }
        status(if (files.size == removed) "Caché limpia" else "Archivos temporales eliminados: $removed de ${files.size}")
    }

    fun backup(uri: Uri, preferences: DashboardPreferences, restore: Boolean) = runTask(
        if (restore) "Restaurando copia…" else "Guardando copia…"
    ) {
        val backup = DashboardBackup(context, library, preferences)
        if (restore) {
            val count = backup.restore(uri)
            refreshLibrary()
            status("Copia restaurada · $count APK importados")
        } else {
            backup.save(uri)
            status("Copia de seguridad guardada")
        }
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

data class ScreenState(
    val apps: List<AppEntry> = emptyList(),
    val apks: List<SavedApk> = emptyList(),
    val archives: Map<String, ArchiveDetails> = emptyMap(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val cloning: Boolean = false,
    val cloneLabel: String = "",
    val cloneProgress: CloneProgress? = null,
    val status: String = "",
    val error: String? = null,
    val completed: SavedApk? = null
)

data class ArchiveDetails(val version: String, val versionCode: Long?)
