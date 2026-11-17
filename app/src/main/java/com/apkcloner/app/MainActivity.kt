package com.apkcloner.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.databinding.ActivityMainBinding
import com.apkcloner.app.databinding.DialogCloneBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val model: MainViewModel by viewModels()
    private lateinit var apps: AppListAdapter
    private lateinit var library: LibraryAdapter
    private var storageForExtraction = false
    private var cloningDialog: AlertDialog? = null
    private var cloningStage: android.widget.TextView? = null
    private var cloningHidden = false

    override fun onDestroy() {
        cloningDialog?.dismiss()
        super.onDestroy()
    }

    private fun renderCloning(state: ScreenState) {
        if (!state.cloning) {
            cloningDialog?.dismiss()
            cloningDialog = null
            cloningHidden = false
            return
        }
        if (cloningDialog == null && !cloningHidden) {
            val content = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding / 2, padding, padding)
            }
            val detail = android.widget.TextView(this).apply {
                text = "${state.cloneLabel}\nPuedes seguir usando el teléfono. El APK aparecerá en Mis APK al terminar."
            }
            content.addView(detail)
            content.addView(com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
                isIndeterminate = true
            }, android.widget.LinearLayout.LayoutParams(-1, (4 * resources.displayMetrics.density).toInt()).apply {
                topMargin = (20 * resources.displayMetrics.density).toInt()
                bottomMargin = topMargin
            })
            cloningStage = android.widget.TextView(this)
            content.addView(cloningStage)
            cloningDialog = MaterialAlertDialogBuilder(this).setTitle("Clonando app")
                .setView(content).setCancelable(false)
                .setNegativeButton("Continuar en segundo plano") { _, _ -> cloningHidden = true; cloningDialog = null }
                .create().also { it.show() }
        }
        cloningStage?.text = state.status
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = model.pendingExportId
        model.pendingExportId = null
        if (granted) {
            if (storageForExtraction) model.extractAll()
            else model.state.value.apks.find { it.id == id }?.let { model.export(it) }
        } else model.status("Sin permiso de almacenamiento. Tus APK siguen disponibles en Mis APK.")
        storageForExtraction = false
    }

    private val installPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = model.pendingInstallId
        model.pendingInstallId = null
        if (InstallManager(this).canInstall()) {
            id?.let { model.installById(it) }
        } else model.status("Instalación sin autorizar. Puedes volver a intentarlo desde Mis APK.")
        render(model.state.value)
    }

    private val importApk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.query = ""; binding.search.setText(""); model.librarySelected = true; binding.navigation.selectedItemId = R.id.nav_library; model.importApk(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        if (savedInstanceState != null) {
            model.pendingInstallId = savedInstanceState.getString("pendingInstall")
            model.pendingExportId = savedInstanceState.getString("pendingExport")
            storageForExtraction = savedInstanceState.getBoolean("storageForExtraction")
            model.librarySelected = savedInstanceState.getBoolean("librarySelected")
            model.showSystem = savedInstanceState.getBoolean("showSystem")
            model.query = savedInstanceState.getString("query").orEmpty()
        }
        apps = AppListAdapter { if (!model.state.value.busy) showCloneDialog(it) }
        library = LibraryAdapter(onInstall = { requestInstall(it) }, onMore = { showApkOptions(it) })
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.search.setText(model.query)
        binding.search.addTextChangedListener { model.query = it?.toString().orEmpty(); render(model.state.value) }
        binding.systemApps.isChecked = model.showSystem
        binding.systemApps.setOnCheckedChangeListener { _, checked -> model.showSystem = checked; render(model.state.value) }
        binding.navigation.setOnItemSelectedListener {
            model.librarySelected = it.itemId == R.id.nav_library
            selectSection()
            true
        }
        binding.importButton.setOnClickListener {
            importApk.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        }
        binding.permissionButton.setOnClickListener { openInstallSettings() }
        binding.toolbar.inflateMenu(R.menu.main_actions)
        binding.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_diagnostics -> {
                    val report = listOf("last-clone.txt", "last-install.txt").mapNotNull { name ->
                        java.io.File(filesDir, name).takeIf { it.exists() }?.readText()
                    }.joinToString("\n\n").ifBlank { "Todavía no hay operaciones registradas." }
                    MaterialAlertDialogBuilder(this).setTitle("Diagnóstico de clonación").setMessage(report)
                        .setPositiveButton("Copiar") { _, _ ->
                            getSystemService(android.content.ClipboardManager::class.java)
                                .setPrimaryClip(android.content.ClipData.newPlainText("Diagnóstico APK Cloner", report))
                        }.setNegativeButton("Cerrar", null).show()
                }
                R.id.action_refresh -> model.refresh()
                R.id.action_extract -> confirmExtraction()
                R.id.action_about -> MaterialAlertDialogBuilder(this)
                    .setTitle("APK Cloner · ${BuildConfig.VERSION_NAME}")
                    .setMessage("Tu espacio personal para clonar aplicaciones.\n\nLos clones empiezan sin los datos ni las sesiones de la app original. Algunas apps pueden rechazar una firma nueva.\n\nLos APK quedan en Mis APK y se copian a Descargas/APKCloner. Para recuperar archivos anteriores, usa Importar APK.\n\n${SigningIdentity.describe(this)}")
                    .setPositiveButton("Entendido", null).show()
            }
            true
        }
        binding.navigation.selectedItemId = if (model.librarySelected) R.id.nav_library else R.id.nav_apps
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { state ->
                    render(state)
                    state.error?.let { message ->
                        model.clearError()
                        MaterialAlertDialogBuilder(this@MainActivity).setTitle("No se pudo completar")
                            .setMessage(message).setPositiveButton("Entendido", null).show()
                    }
                    state.completed?.let { item ->
                        model.clearCompleted()
                        model.query = ""
                        binding.search.setText("")
                        model.librarySelected = true
                        binding.navigation.selectedItemId = R.id.nav_library
                        MaterialAlertDialogBuilder(this@MainActivity).setTitle("${item.label} está listo")
                            .setMessage("Tu APK está en Mis APK. Puedes instalarlo ahora o volver cuando quieras.\n\nAndroid te pedirá confirmar la instalación.")
                            .setPositiveButton("Instalar ahora") { _, _ -> requestInstall(item) }
                            .setNegativeButton("Después", null).show()
                    }
                }
            }
        }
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingInstall", model.pendingInstallId)
        outState.putString("pendingExport", model.pendingExportId)
        outState.putBoolean("storageForExtraction", storageForExtraction)
        outState.putBoolean("librarySelected", model.librarySelected)
        outState.putBoolean("showSystem", model.showSystem)
        outState.putString("query", model.query)
    }

    private fun selectSection() {
        binding.recycler.adapter = if (model.librarySelected) library else apps
        render(model.state.value)
    }

    private fun render(state: ScreenState) {
        renderCloning(state)
        val showingLibrary = model.librarySelected
        val compact = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        binding.controls.orientation = if (compact) android.widget.LinearLayout.HORIZONTAL else android.widget.LinearLayout.VERTICAL
        binding.controls.setPadding(binding.controls.paddingLeft, if (compact) 0 else (16 * resources.displayMetrics.density).toInt(), binding.controls.paddingRight, 0)
        binding.searchLayout.layoutParams = (binding.searchLayout.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
            width = if (compact) 0 else android.view.ViewGroup.LayoutParams.MATCH_PARENT
            weight = if (compact) 1f else 0f
            topMargin = if (compact) 0 else (10 * resources.displayMetrics.density).toInt()
        }
        listOf(binding.importButton, binding.systemApps).forEach { control ->
            control.layoutParams = (control.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                width = if (compact) android.view.ViewGroup.LayoutParams.WRAP_CONTENT else android.view.ViewGroup.LayoutParams.MATCH_PARENT
            }
        }
        binding.statusText.visibility = if (compact || state.status.isBlank()) View.GONE else View.VISIBLE
        binding.sectionTitle.visibility = if (compact) View.GONE else View.VISIBLE
        binding.sectionDescription.visibility = if (compact) View.GONE else View.VISIBLE
        binding.heroCard.visibility = if (resources.getBoolean(R.bool.show_hero) && !showingLibrary && resources.configuration.fontScale < 1.4f) View.VISIBLE else View.GONE
        binding.sectionTitle.text = if (showingLibrary) "Mis APK" else "Tus aplicaciones"
        binding.sectionDescription.text = if (showingLibrary) "Tus clones, listos cuando tú quieras." else "Elige una app. Dale su propio espacio."
        binding.searchLayout.hint = if (showingLibrary) "Buscar en tu biblioteca" else "Buscar una aplicación"
        binding.systemApps.visibility = if (showingLibrary) View.GONE else View.VISIBLE
        binding.importButton.visibility = if (showingLibrary) View.VISIBLE else View.GONE
        binding.permissionCard.visibility = if (showingLibrary && !compact && !InstallManager(this).canInstall()) View.VISIBLE else View.GONE
        binding.progress.visibility = if (state.busy || state.loading) View.VISIBLE else View.GONE
        binding.statusText.text = state.status
        binding.importButton.isEnabled = !state.busy
        binding.permissionButton.isEnabled = !state.busy
        binding.toolbar.menu.findItem(R.id.action_extract)?.isEnabled = !state.busy
        binding.appCount.text = state.apps.count { it.isUserApp }.toString()
        binding.cloneCount.text = state.apks.size.toString()
        val q = model.query.trim()
        val count = if (showingLibrary) {
            val filtered = state.apks.filter { it.label.contains(q, true) || it.packageName.contains(q, true) }
            library.submit(filtered, state.busy)
            filtered.size
        } else {
            val filtered = state.apps.filter { (it.isUserApp || model.showSystem) &&
                (it.appName.contains(q, true) || it.packageName.contains(q, true)) }
            apps.submitList(filtered)
            filtered.size
        }
        binding.emptyState.visibility = if (!state.loading && count == 0) View.VISIBLE else View.GONE
        binding.emptyTitle.text = if (q.isNotBlank()) "Sin coincidencias" else if (showingLibrary) "Tu primer clon empieza aquí" else "No hay aplicaciones disponibles"
        binding.emptyDescription.text = if (q.isNotBlank()) "Prueba con otro nombre o borra la búsqueda." else if (showingLibrary)
            "Crea un clon desde Aplicaciones o importa un APK que ya tengas guardado." else "Actualiza la lista desde el menú superior."
    }

    private fun showCloneDialog(entry: AppEntry) {
        val form = DialogCloneBinding.inflate(layoutInflater)
        form.originalName.text = entry.appName
        form.originalIcon.setImageResource(R.drawable.ic_apps)
        lifecycleScope.launch { AppIcons.load(applicationContext, entry.packageName)?.let { form.originalIcon.setImageDrawable(it) } }
        form.nameInput.setText("${entry.appName} (Clon)")
        form.suffixInput.setText(model.nextSuffix(entry))
        form.suffixInput.addTextChangedListener { form.previewPackage.text = entry.packageName + it.toString() }
        form.previewPackage.text = entry.packageName + form.suffixInput.text.toString()
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Crea tu clon").setView(form.root)
            .setPositiveButton("Crear clon", null).setNegativeButton("Cancelar", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = form.nameInput.text.toString().trim()
                val suffix = form.suffixInput.text.toString().trim()
                form.nameLayout.error = null
                form.suffixLayout.error = null
                when {
                    name.isBlank() || name.length > 60 -> form.nameLayout.error = "Escribe un nombre de 1 a 60 caracteres"
                    !ClonePipeline.SUFFIX_REGEX.matches(suffix) -> form.suffixLayout.error = "Usa un sufijo como .clone o .trabajo"
                    model.packageTaken(entry.packageName + suffix) -> form.suffixLayout.error = "Ya existe. Usa otro sufijo para crear un clon independiente."
                    else -> {
                        dialog.dismiss()
                        model.clone(entry, suffix, name, form.adaptCode.isChecked)
                        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                                this, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun requestInstall(item: SavedApk) {
        if (model.state.value.busy) return
        if (InstallManager(this).canInstall()) model.install(item)
        else MaterialAlertDialogBuilder(this).setTitle("Permitir la instalación")
            .setMessage("Activa «Permitir desde esta fuente» para APK Cloner. Al volver, continuaremos con ${item.label}.")
            .setPositiveButton("Abrir ajustes") { _, _ -> model.pendingInstallId = item.id; openInstallSettings() }
            .setNegativeButton("Ahora no", null).show()
    }

    private fun openInstallSettings() {
        try { installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
        catch (_: Exception) { model.status("Abre Ajustes → Aplicaciones → APK Cloner → Instalar apps desconocidas.") }
    }

    private fun showApkOptions(item: SavedApk) {
        if (model.state.value.busy) return
        val installed = CloneManager.isInstalled(this, item.packageName)
        val actions = if (installed) arrayOf("Abrir aplicación", "Analizar APK", "Guardar copia en Descargas", "Quitar de Mis APK")
            else arrayOf("Analizar APK", "Guardar copia en Descargas", "Quitar de Mis APK")
        MaterialAlertDialogBuilder(this).setTitle(item.label).setItems(actions) { _, index ->
            when (actions[index]) {
                "Abrir aplicación" -> {
                    val intent = packageManager.getLaunchIntentForPackage(item.packageName)
                    if (intent != null) runCatching { startActivity(intent) }.onFailure { model.status("No se pudo abrir la aplicación") }
                    else model.status("Esta aplicación no tiene una pantalla de inicio")
                }
                "Analizar APK" -> lifecycleScope.launch {
                    val report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { ApkInspector.report(applicationContext, model.library.file(item)) }.getOrElse { it.message ?: "No se pudo analizar el APK" }
                    }
                    MaterialAlertDialogBuilder(this@MainActivity).setTitle("Análisis de compatibilidad").setMessage(report)
                        .setPositiveButton("Cerrar", null).setNeutralButton("Copiar") { _, _ ->
                            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Análisis APK", report))
                        }.show()
                }
                "Guardar copia en Descargas" -> {
                    if (model.canExport()) model.export(item)
                    else { model.pendingExportId = item.id; storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
                }
                else -> MaterialAlertDialogBuilder(this).setTitle("¿Quitar ${item.label}?")
                    .setMessage("Se eliminará el APK de esta biblioteca. La app instalada y las copias en Descargas se conservarán.")
                    .setPositiveButton("Quitar") { _, _ -> model.remove(item) }.setNegativeButton("Cancelar", null).show()
            }
        }.show()
    }

    private fun confirmExtraction() {
        if (model.state.value.busy) return
        MaterialAlertDialogBuilder(this).setTitle("Copia de tus aplicaciones")
            .setMessage("Se extraerán los APK originales a Descargas/APKCloner. Puede ocupar bastante espacio. Los APK divididos se guardan por separado.")
            .setPositiveButton("Extraer todas") { _, _ ->
                if (model.canExport()) model.extractAll()
                else { storageForExtraction = true; storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
            }.setNegativeButton("Cancelar", null).show()
    }
}
