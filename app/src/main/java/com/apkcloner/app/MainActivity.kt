package com.apkcloner.app

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputFilter
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.databinding.DialogCloneBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private val model: MainViewModel by viewModels()
    private lateinit var dashboard: DashboardView
    private lateinit var preferences: DashboardPreferences
    private lateinit var settings: DashboardSettings
    private var installAfterImport = false
    private var storageForExtraction = false
    private var pendingExport = emptyList<String>()
    private val updates = ArrayDeque<String>()
    private var installing = false
    private var cloningDialog: AlertDialog? = null
    private var cloningStage: TextView? = null
    private var cloningHidden = false
    private var authentication: (() -> Unit)? = null
    private var authenticationCancelled: (() -> Unit)? = null
    private var biometricSignal: CancellationSignal? = null
    private var unlocked = false
    private var lastStop = 0L

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val ids = pendingExport
        val extracting = storageForExtraction
        pendingExport = emptyList()
        storageForExtraction = false
        if (!granted) model.status("Sin permiso de almacenamiento. Tus APK siguen disponibles en Mis APK.")
        else if (extracting) model.extractAll()
        else export(model.state.value.apks.filter { it.id in ids })
    }

    private val installPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = model.pendingInstallId
        model.pendingInstallId = null
        if (InstallManager(this).canInstall()) {
            model.state.value.apks.firstOrNull { it.id == id }?.let(::startInstall)
        } else {
            updates.clear()
            model.status("Instalación sin autorizar. Puedes volver a intentarlo desde Mis APK.")
        }
    }

    private val installer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installing = false
        model.refresh()
        if (updates.isNotEmpty()) askNextUpdate()
    }

    private val importApk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            dashboard.select(DashboardPage.APK, reset = true)
            model.importApk(uri)
        } else installAfterImport = false
    }

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { model.backup(it, preferences, restore = false) }
    }
    private val readBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.backup(it, preferences, restore = true) }
    }
    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(dashboard::voiceQuery)
    }
    private val confirmCredential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        finishAuthentication(result.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = DashboardPreferences(this)
        settings = DashboardSettings(this, preferences) { needsRecreation ->
            if (needsRecreation) recreate() else dashboard.render(model.state.value, refreshSettings = true)
        }
        window.statusBarColor = NEON_BACKGROUND
        window.navigationBarColor = NEON_BACKGROUND
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        dashboard = DashboardView(this, preferences, lifecycleScope, model.library, ::onAction)
        setContentView(dashboard)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (dashboard.page != DashboardPage.APPS) dashboard.select(DashboardPage.APPS)
                else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        savedInstanceState?.let { restored ->
            dashboard.restore(restored)
            model.pendingInstallId = restored.getString("pendingInstall")
            storageForExtraction = restored.getBoolean("storageForExtraction")
            pendingExport = restored.getStringArrayList("pendingExport").orEmpty()
            installAfterImport = restored.getBoolean("installAfterImport")
            updates.addAll(restored.getStringArrayList("updates").orEmpty())
            installing = restored.getBoolean("installing")
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { state ->
                    dashboard.render(state)
                    renderCloning(state)
                    if (unlocked || !preferences.lock) deliverEvents(state)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (lastStop > 0 && SystemClock.elapsedRealtime() - lastStop > 30_000) unlocked = false
        if (preferences.lock && !unlocked && authentication == null) {
            dashboard.visibility = View.INVISIBLE
            authenticate({
                unlocked = true
                dashboard.visibility = View.VISIBLE
                deliverEvents(model.state.value)
            }, ::finish)
        }
    }

    override fun onStop() {
        lastStop = SystemClock.elapsedRealtime()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
        val prefs = getSharedPreferences("install", MODE_PRIVATE)
        prefs.getString("message", null)?.let {
            model.status(it)
            prefs.edit().remove("message").apply()
        }
    }

    override fun onDestroy() {
        biometricSignal?.cancel()
        cloningDialog?.dismiss()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dashboard.save(outState)
        outState.putString("pendingInstall", model.pendingInstallId)
        outState.putBoolean("storageForExtraction", storageForExtraction)
        outState.putStringArrayList("pendingExport", ArrayList(pendingExport))
        outState.putBoolean("installAfterImport", installAfterImport)
        outState.putStringArrayList("updates", ArrayList(updates))
        outState.putBoolean("installing", installing)
    }

    private fun deliverEvents(state: ScreenState) {
        state.error?.let { message ->
            installAfterImport = false
            model.clearError()
            message("No se pudo completar", message)
        }
        state.completed?.let { item ->
            model.clearCompleted()
            dashboard.select(DashboardPage.APK, reset = true)
            if (installAfterImport) {
                installAfterImport = false
                requestInstall(item)
            } else dialog("${item.label} está listo").setMessage("Tu APK está en Mis APK. Android te pedirá confirmar la instalación.")
                .setPositiveButton("Instalar ahora") { _, _ -> requestInstall(item) }
                .setNegativeButton("Después", null).show()
        }
    }

    private fun renderCloning(state: ScreenState) {
        if (!state.cloning) {
            cloningDialog?.dismiss()
            cloningDialog = null
            cloningHidden = false
            return
        }
        if (preferences.lock && !unlocked) return
        if (cloningDialog == null && !cloningHidden) {
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding / 2, padding, padding)
                addView(TextView(this@MainActivity).apply {
                    text = "${state.cloneLabel}\nPuedes seguir usando el teléfono. El APK aparecerá en Mis APK al terminar."
                })
                addView(com.google.android.material.progressindicator.LinearProgressIndicator(this@MainActivity).apply {
                    isIndeterminate = true
                })
                cloningStage = TextView(this@MainActivity).also(::addView)
            }
            cloningDialog = dialog("Clonando app").setView(content).setCancelable(false)
                .setNegativeButton("Continuar en segundo plano") { _, _ -> cloningHidden = true; cloningDialog = null }
                .create().also(AlertDialog::show)
        }
        cloningStage?.text = state.status
    }

    private fun onAction(command: DashboardAction, item: SavedApk?, app: AppEntry?) {
        when (command) {
            DashboardAction.CREATE -> chooseApplication()
            DashboardAction.CLONE -> app?.let(::showCloneDialog)
            DashboardAction.APP_MENU -> app?.let(::appOptions)
            DashboardAction.TOOLS -> tools()
            DashboardAction.ALERTS -> message("Notificaciones", model.state.value.status.ifBlank { "No hay operaciones recientes." },
                "Configurar" to { settings.show(DashboardAction.NOTIFICATIONS) })
            DashboardAction.MORE -> if (dashboard.page == DashboardPage.CLONES) cloneTools() else tools()
            DashboardAction.HELP -> message("Mis clones", "Crea un clon para instalarlo junto a la app original. Las fichas muestran los APK guardados y cuáles están instalados. Los clones empiezan con sus propios datos.")
            DashboardAction.VOICE -> startVoiceSearch()
            DashboardAction.CLONE_MENU -> item?.let(::cloneOptions)
            DashboardAction.DUPLICATE -> chooseClone("Duplicar clon", ::duplicate)
            DashboardAction.MANAGE -> chooseClone("Administrar clones", ::cloneOptions)
            DashboardAction.CACHE -> if (!installing && !model.state.value.busy) {
                confirm("Limpiar caché", "Se borrarán los archivos temporales de APK Cloner.", "Limpiar", model::cleanCache)
            }
            DashboardAction.CLONE_STORAGE -> showStorage(clonesOnly = true)
            DashboardAction.OPEN_CLONE -> item?.let { openApp(it.packageName) }
            DashboardAction.IMPORT -> openApkPicker(install = false)
            DashboardAction.INSTALL_FILE -> openApkPicker(install = true)
            DashboardAction.EXPORT_ALL -> selectApks("Exportar APK", ::export)
            DashboardAction.UPDATE_ALL -> prepareUpdates()
            DashboardAction.SHARE_ALL -> selectApks("Compartir APK", ::share)
            DashboardAction.CLEAN_APKS -> selectApks("Limpiar APK") { selected ->
                confirm("¿Quitar ${selected.size} APK?", "Se quitarán los archivos de la biblioteca. Las aplicaciones instaladas y las copias en Descargas se conservarán.", "Quitar") { model.removeAll(selected) }
            }
            DashboardAction.INSTALL -> item?.let(::requestInstall)
            DashboardAction.SHARE -> item?.let { share(listOf(it)) }
            DashboardAction.UNINSTALL -> item?.let { uninstall(it.packageName, it.label) }
            DashboardAction.DETAILS -> item?.let(::details)
            DashboardAction.PERMISSIONS -> permissions(item)
            DashboardAction.STORAGE -> if (item == null) showStorage() else showApkStorage(item)
            DashboardAction.EXPORT -> item?.let { export(listOf(it)) }
            DashboardAction.APK_MENU -> item?.let(::apkOptions)
            else -> settings.show(command)
        }
    }

    private fun chooseApplication() {
        val apps = model.state.value.apps.filter { it.isUserApp || dashboard.showSystem }
        if (apps.isEmpty()) return message("Clonar app", "No hay aplicaciones para clonar. Activa Mostrar apps del sistema si corresponde.")
        choose("Clonar app", apps.map { it.appName }) { showCloneDialog(apps[it]) }
    }

    private fun chooseClone(title: String, selected: (SavedApk) -> Unit) {
        val clones = model.state.value.apks.filterNot { it.imported }
        if (clones.isEmpty()) return message(title, "Aún no tienes clones en la biblioteca.")
        choose(title, clones.map { it.label }) { selected(clones[it]) }
    }

    private fun showCloneDialog(entry: AppEntry) {
        if (model.state.value.busy) return
        val form = DialogCloneBinding.inflate(layoutInflater)
        form.originalName.text = entry.appName
        form.originalIcon.setImageResource(R.drawable.ic_apps)
        lifecycleScope.launch { AppIcons.load(applicationContext, entry.packageName)?.let(form.originalIcon::setImageDrawable) }
        form.nameInput.setText("${entry.appName} (Clon)")
        form.suffixInput.setText(model.nextSuffix(entry))
        form.adaptCode.isChecked = preferences.adaptCode
        form.suffixInput.addTextChangedListener { form.previewPackage.text = entry.packageName + it.toString() }
        form.previewPackage.text = entry.packageName + form.suffixInput.text.toString()
        val popup = dialog("Crea tu clon").setView(form.root)
            .setPositiveButton("Crear clon", null).setNegativeButton("Cancelar", null).create()
        popup.setOnShowListener {
            popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = form.nameInput.text.toString().trim()
                val suffix = form.suffixInput.text.toString().trim()
                form.nameLayout.error = null
                form.suffixLayout.error = null
                when {
                    name.isBlank() || name.length > 60 -> form.nameLayout.error = "Escribe un nombre de 1 a 60 caracteres"
                    !ClonePipeline.SUFFIX_REGEX.matches(suffix) -> form.suffixLayout.error = "Usa un sufijo como .clone o .trabajo"
                    model.packageTaken(entry.packageName + suffix) -> form.suffixLayout.error = "Ya existe. Usa otro sufijo para crear un clon independiente."
                    else -> {
                        popup.dismiss()
                        model.clone(entry, suffix, name, form.adaptCode.isChecked)
                        if (preferences.notifications && Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
            }
        }
        popup.show()
    }

    private fun duplicate(item: SavedApk) {
        val apps = model.state.value.apps
        val original = apps.firstOrNull { it.packageName == item.originalPackage }
            ?: apps.filter { item.packageName.startsWith(it.packageName + ".") }.maxByOrNull { it.packageName.length }
        if (original == null) message("Duplicar clon", "Instala la aplicación original para crear otra copia independiente.")
        else showCloneDialog(original)
    }

    private fun cloneOptions(item: SavedApk) {
        val installed = CloneManager.isInstalled(this, item.packageName)
        val paused = preferences.paused(item.packageName)
        val options = linkedMapOf<String, () -> Unit>()
        options["Editar nombre"] = { editName(item) }
        options["Duplicar clon"] = { duplicate(item) }
        options["Permisos"] = { permissions(item) }
        options["Almacenamiento"] = { showApkStorage(item) }
        options["Información"] = { details(item) }
        options[if (paused) "Reanudar clon" else "Pausar clon"] = {
            if (paused) togglePause(item)
            else confirm("Pausar clon", "El clon dejará de abrirse desde APK Cloner. Android seguirá administrando su actividad y sus notificaciones.", "Pausar") { togglePause(item) }
        }
        if (installed) options["Desinstalar del dispositivo"] = { uninstall(item.packageName, item.label) }
        else options["Instalar clon"] = { requestInstall(item) }
        options["Eliminar clon"] = { confirm("Eliminar clon", "Se borrará el APK guardado. Puedes desinstalar la app desde el menú del clon.", "Eliminar") { model.remove(item) } }
        menu(item.label, options)
    }

    private fun togglePause(item: SavedApk) {
        preferences.togglePaused(item.packageName)
        dashboard.render(model.state.value, refreshSettings = true)
        model.status(if (preferences.paused(item.packageName)) "Clon pausado" else "Clon reanudado")
    }

    private fun editName(item: SavedApk) {
        val name = EditText(this).apply {
            filters = arrayOf(InputFilter.LengthFilter(60))
            setSingleLine()
            setText(item.label)
        }
        val box = dialog("Editar nombre").setMessage("El nombre se muestra en la biblioteca de APK Cloner.")
            .setView(name).setPositiveButton("Guardar", null).setNegativeButton("Cancelar", null).create()
        box.setOnShowListener {
            box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val label = name.text.toString().trim()
                if (label.isBlank()) name.error = "Escribe un nombre"
                else { model.rename(item, label); box.dismiss() }
            }
        }
        box.show()
    }

    private fun appOptions(app: AppEntry) = menu(app.appName, linkedMapOf(
        "Abrir aplicación" to { openApp(app.packageName) },
        "Clonar app" to { showCloneDialog(app) },
        "Detalles y permisos" to { openAppSettings(app.packageName) }
    ))

    private fun apkOptions(item: SavedApk) {
        val options = linkedMapOf<String, () -> Unit>()
        if (CloneManager.isInstalled(this, item.packageName)) options["Abrir aplicación"] = { openApp(item.packageName) }
        options[if (preferences.favorite(item.packageName)) "Quitar de favoritos" else "Añadir a favoritos"] = {
            preferences.toggleFavorite(item.packageName)
            dashboard.render(model.state.value, refreshSettings = true)
        }
        options["Analizar APK"] = { details(item) }
        options["Compartir"] = { share(listOf(item)) }
        options["Guardar copia en Descargas"] = { export(listOf(item)) }
        options["Quitar de Mis APK"] = {
            confirm("¿Quitar ${item.label}?", "Se eliminará el archivo de esta biblioteca. La app instalada y las copias en Descargas se conservarán.", "Quitar") { model.remove(item) }
        }
        menu(item.label, options)
    }

    private fun requestInstall(item: SavedApk) {
        if (model.state.value.busy || installing) return
        if (InstallManager(this).canInstall()) startInstall(item)
        else dialog("Permitir la instalación")
            .setMessage("Activa «Permitir desde esta fuente» para APK Cloner. Al volver, continuaremos con ${item.label}.")
            .setPositiveButton("Abrir ajustes") { _, _ ->
                model.pendingInstallId = item.id
                launchOrReport { installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            }.setNegativeButton("Ahora no") { _, _ -> updates.clear() }
            .setOnCancelListener { updates.clear() }.show()
    }

    private fun startInstall(item: SavedApk) {
        launchOrReport {
            val file = model.library.file(item)
            require(file.isFile && file.length() > 0) { "El APK ya no está disponible." }
            installer.launch(Intent(this, InstallerActivity::class.java).putExtra("apkPath", file.absolutePath)
                .putExtra("expectedPackage", item.packageName))
            installing = true
        }
    }

    private fun prepareUpdates() {
        if (model.state.value.busy || installing) return
        val eligible = dashboard.updates()
        if (eligible.isEmpty()) return message("Actualizar todo", "No tienes APK guardados con una versión posterior a la instalada.")
        confirm("Actualizar ${eligible.size} aplicaciones", "Android pedirá confirmar cada instalación.", "Continuar") {
            updates.clear()
            updates.addAll(eligible.map { it.id })
            askNextUpdate()
        }
    }

    private fun askNextUpdate() {
        while (updates.isNotEmpty()) {
            val id = updates.removeFirst()
            val item = model.state.value.apks.firstOrNull { it.id == id } ?: continue
            requestInstall(item)
            return
        }
    }

    private fun uninstall(pkg: String, label: String) {
        if (pkg == packageName) return message("Desinstalar", "Para quitar APK Cloner, usa los ajustes de Android.")
        confirm("Desinstalar $label", "Android te pedirá confirmar la desinstalación. El APK guardado seguirá en Mis APK.", "Continuar") {
            openSystem(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
        }
    }

    private fun openApp(pkg: String) {
        if (preferences.paused(pkg)) {
            message("Clon pausado", "Reanúdalo en Mis clones para abrirlo desde APK Cloner.")
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) openSystem(launch)
        else model.status("Esta aplicación no tiene una pantalla de inicio disponible.")
    }

    private fun permissions(item: SavedApk?) {
        if (item == null) return openAppSettings(packageName)
        if (CloneManager.isInstalled(this, item.packageName)) return openAppSettings(item.packageName)
        lifecycleScope.launch {
            val requested = withContext(Dispatchers.IO) {
                packageManager.getPackageArchiveInfo(model.library.file(item).path, PackageManager.GET_PERMISSIONS)
                    ?.requestedPermissions.orEmpty()
            }
            message("Permisos de ${item.label}", requested.joinToString("\n").ifBlank { "El APK no declara permisos." })
        }
    }

    private fun openAppSettings(pkg: String) =
        openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

    private fun details(item: SavedApk) {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching { ApkInspector.report(applicationContext, model.library.file(item)) }
                    .getOrElse { it.message ?: "No se pudo analizar el APK" }
            }
            dialog("Detalles de ${item.label}").setMessage(report).setPositiveButton("Cerrar", null)
                .setNeutralButton("Copiar") { _, _ -> copy("Análisis APK", report) }.show()
        }
    }

    internal fun showStorage(clonesOnly: Boolean = false) {
        val items = model.state.value.apks.filter { !clonesOnly || !it.imported }
        val title = if (clonesOnly) "Almacenamiento de clones" else "Almacenamiento"
        val report = "${items.size} APK · ${size(items.sumOf { it.size })}\nEspacio libre en el dispositivo: ${size(filesDir.usableSpace)}"
        dialog(title).setMessage(report).setPositiveButton("Cerrar", null)
            .setNeutralButton("Limpiar caché") { _, _ -> onAction(DashboardAction.CACHE, null, null) }
            .setNegativeButton("Ajustes de Android") { _, _ -> openSystem(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }.show()
    }

    private fun showApkStorage(item: SavedApk) {
        val installed = model.state.value.apps.firstOrNull { it.packageName == item.packageName }
        val report = buildString {
            append("Archivo guardado: ${size(item.size)}")
            if (installed != null) append("\nTamaño de los APK instalados: ${size(installed.size)}")
        }
        val popup = dialog("Almacenamiento · ${item.label}").setMessage(report).setPositiveButton("Cerrar", null)
        if (installed != null) popup.setNeutralButton("Ajustes de la app") { _, _ -> openAppSettings(item.packageName) }
        popup.show()
    }

    private fun openApkPicker(install: Boolean) {
        if (model.state.value.busy) return
        installAfterImport = install
        importApk.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
    }

    private fun selectApks(title: String, selected: (List<SavedApk>) -> Unit) {
        if (model.state.value.busy) return
        val items = model.state.value.apks
        if (items.isEmpty()) return message(title, "No hay archivos guardados en Mis APK.")
        val checked = BooleanArray(items.size)
        dialog(title).setMultiChoiceItems(items.map { it.label }.toTypedArray(), checked) { _, i, value -> checked[i] = value }
            .setPositiveButton("Continuar") { _, _ ->
                val selection = items.filterIndexed { index, _ -> checked[index] }
                if (selection.isEmpty()) model.status("Selecciona al menos un APK.")
                else selected(selection)
            }.setNeutralButton("Todos") { _, _ -> selected(items) }.setNegativeButton("Cancelar", null).show()
    }

    private fun export(items: List<SavedApk>) {
        if (model.state.value.busy || items.isEmpty()) return
        if (model.canExport()) {
            if (items.size == 1) model.export(items.first()) else model.exportAll(items)
        } else {
            pendingExport = items.map { it.id }
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    private fun share(items: List<SavedApk>) {
        launchOrReport {
            val uris = items.map { item ->
                val file = model.library.file(item)
                require(file.isFile) { "Falta el archivo de ${item.label}." }
                FileProvider.getUriForFile(this, "$packageName.apkfiles", file)
            }
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            send.type = "application/vnd.android.package-archive"
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("APK", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            startActivity(Intent.createChooser(send, "Compartir APK"))
        }
    }

    internal fun chooseBackup() {
        if (model.state.value.busy) return
        menu("Copias de seguridad", linkedMapOf(
            "Crear copia de la biblioteca y ajustes" to { createBackup.launch("APKCloner-copia.zip") },
            "Restaurar una copia" to {
                confirm("Restaurar copia", "Se añadirán los APK de la copia y se restaurarán los ajustes del perfil local.", "Elegir archivo") {
                    readBackup.launch(arrayOf("application/zip", "application/octet-stream"))
                }
            }
        ))
    }

    private fun tools() = menu("Herramientas", linkedMapOf(
        "Actualizar lista" to { model.refresh(); model.status("Lista actualizada") },
        "Extraer todas" to { confirmExtraction() },
        "Diagnóstico de clonación" to { diagnostics() },
        "Copias de seguridad" to { chooseBackup() },
        "Ajustes" to { dashboard.select(DashboardPage.SETTINGS) },
        "Acerca de APK Cloner" to { settings.show(DashboardAction.ABOUT); Unit }
    ))

    private fun cloneTools() = menu("Más opciones", linkedMapOf(
        "Actualizar lista" to model::refresh,
        "Configuración de clonación" to { settings.show(DashboardAction.CLONE_SETTINGS); Unit },
        "Diagnóstico de clonación" to { diagnostics() },
        "Copias de seguridad" to { chooseBackup() }
    ))

    private fun confirmExtraction() {
        if (model.state.value.busy) return
        confirm("Copia de tus aplicaciones", "Se extraerán los APK originales a Descargas/APKCloner. Los APK divididos se guardarán por separado.", "Extraer todas") {
            if (model.canExport()) model.extractAll()
            else {
                storageForExtraction = true
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    private fun diagnostics() {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                listOf("last-clone.txt", "last-install.txt").mapNotNull { name ->
                    runCatching { File(filesDir, name).takeIf(File::exists)?.readText() }.getOrNull()
                }.joinToString("\n\n").ifBlank { "Todavía no hay operaciones registradas." }
            }
            dialog("Diagnóstico de clonación").setMessage(report)
                .setPositiveButton("Cerrar", null).setNeutralButton("Copiar") { _, _ -> copy("Diagnóstico APK Cloner", report) }.show()
        }
    }

    private fun startVoiceSearch() = launchOrReport {
        voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (preferences.locale == "Español (España)") "es-ES" else "es-PE")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
    }

    @Suppress("DEPRECATION")
    internal fun authenticate(success: () -> Unit, cancelled: () -> Unit = {}) {
        if (authentication != null) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) {
            preferences.lock = false
            success()
            return
        }
        authentication = success
        authenticationCancelled = cancelled
        if (Build.VERSION.SDK_INT >= 30) {
            val signal = CancellationSignal()
            biometricSignal = signal
            BiometricPrompt.Builder(this).setTitle("Desbloquear APK Cloner")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finishAuthentication(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finishAuthentication(false)
                })
        } else {
            val intent = keyguard.createConfirmDeviceCredentialIntent("Desbloquear APK Cloner", "Usa el PIN del dispositivo.")
            if (intent == null) finishAuthentication(false) else confirmCredential.launch(intent)
        }
    }

    private fun finishAuthentication(success: Boolean) {
        val result = if (success) authentication else authenticationCancelled
        authentication = null
        authenticationCancelled = null
        biometricSignal = null
        if (!isDestroyed && !isChangingConfigurations) result?.invoke()
    }

    internal fun openSystem(intent: Intent) = launchOrReport { startActivity(intent) }

    private fun launchOrReport(launch: () -> Unit) {
        runCatching(launch).onFailure { message("No se pudo abrir", it.message ?: "No hay una aplicación disponible para esta acción.") }
    }

    private fun choose(title: String, options: List<String>, select: (Int) -> Unit) {
        dialog(title).setItems(options.toTypedArray()) { _, index -> select(index) }
            .setNegativeButton("Cerrar", null).show()
    }

    private fun menu(title: String, actions: LinkedHashMap<String, () -> Unit>) =
        choose(title, actions.keys.toList()) { actions.values.elementAt(it)() }

    private fun dialog(title: String) = MaterialAlertDialogBuilder(this).setTitle(title)

    private fun message(title: String, body: String, option: Pair<String, () -> Unit>? = null) {
        val box = dialog(title).setMessage(body).setPositiveButton("Cerrar", null)
        option?.let { (label, action) -> box.setNeutralButton(label) { _, _ -> action() } }
        box.show()
    }

    private fun confirm(title: String, body: String, verb: String, action: () -> Unit) {
        dialog(title).setMessage(body).setPositiveButton(verb) { _, _ -> action() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun copy(label: String, value: String) =
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
    private fun size(bytes: Long) = Formatter.formatShortFileSize(this, bytes)
}
