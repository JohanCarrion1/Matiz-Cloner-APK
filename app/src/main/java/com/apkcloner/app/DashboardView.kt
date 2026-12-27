package com.apkcloner.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.InputType
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.widget.addTextChangedListener
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class DashboardPage(val label: String, val icon: Glyph) {
    APPS("Aplicaciones", Glyph.APPS), CLONES("Mis clones", Glyph.COPY),
    APK("Mis APK", Glyph.DOWNLOAD), SETTINGS("Ajustes", Glyph.SETTINGS)
}

internal enum class DashboardAction {
    CREATE, TOOLS, ALERTS, MORE, HELP, VOICE, APP_MENU, CLONE, CLONE_MENU,
    CLONE_STORAGE, CLONE_SETTINGS, OPEN_CLONE, IMPORT, INSTALL, DETAILS, PERMISSIONS, STORAGE, APK_MENU, APK_LIBRARY_MENU,
    PROFILE, APPEARANCE, NOTIFICATIONS, LANGUAGE, ACCESSIBILITY, PRIVACY, SECURITY, BACKUP, ABOUT, SIGN_OUT
}

internal class DashboardView(
    context: Context,
    private val preferences: DashboardPreferences,
    private val scope: CoroutineScope,
    private val library: CloneLibrary,
    private val action: (DashboardAction, SavedApk?, AppEntry?) -> Unit
) : LinearLayout(context) {
    private val ui = MatizUi(context, preferences)
    private val top = ui.row()
    private val nav = ui.row()
    private val status = ui.text("", 11, secondary = true)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.accent)
    }
    private val recycler = RecyclerView(context).apply {
        id = R.id.recycler
        clipToPadding = false
        setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(12))
        itemAnimator = null
    }
    private val rows = DashboardAdapter()
    private val gridManager = GridLayoutManager(context, 1).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) =
                if (rows.currentList.getOrNull(position) is Row.Entry) 1 else spanCount
        }
    }
    private val filters = IntArray(DashboardPage.entries.size)
    private val grid = BooleanArray(DashboardPage.entries.size)
    private val order = IntArray(DashboardPage.entries.size)
    private val queries = Array(DashboardPage.entries.size) { "" }
    private var apkType = 0
    var showSystem = false
    var page = DashboardPage.APPS
        private set
    private var state = ScreenState()
    private var installedApps = emptyMap<String, AppEntry>()
    private val self by lazy {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val app = info.applicationInfo
        AppEntry("Matiz", info.packageName, info.versionName.orEmpty(), true, null,
            app.sourceDir, app.splitSourceDirs, PackageInfoCompat.getLongVersionCode(info), info.lastUpdateTime)
    }
    private var search: EditText? = null
    private var header = ui.column()
    private var initialized = false

    init {
        orientation = VERTICAL
        setBackgroundColor(MATIZ_BACKGROUND)
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(60)))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(2)))
        addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(status.apply {
            setPadding(ui.dp(13), ui.dp(4), ui.dp(13), ui.dp(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(ui.divider())
        addView(nav, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(62)))
        recycler.layoutManager = gridManager
        recycler.adapter = rows
        rebuild()
    }

    fun select(next: DashboardPage, reset: Boolean = false) {
        if (next != page || reset) {
            page = next
            if (reset) {
                queries[page.ordinal] = ""
                filters[page.ordinal] = 0
            }
            rebuild()
            recycler.scrollToPosition(0)
        }
    }

    fun save(bundle: android.os.Bundle) {
        bundle.putString("dashboardPage", page.name)
        bundle.putIntArray("dashboardFilters", filters)
        bundle.putBooleanArray("dashboardGrid", grid)
        bundle.putIntArray("dashboardOrder", order)
        bundle.putStringArray("dashboardQueries", queries)
        bundle.putBoolean("dashboardSystem", showSystem)
        bundle.putInt("dashboardApkType", apkType)
    }

    fun restore(bundle: android.os.Bundle) {
        bundle.getString("dashboardPage")?.let { name -> page = DashboardPage.entries.firstOrNull { it.name == name } ?: page }
        bundle.getIntArray("dashboardFilters")?.copyInto(filters)
        bundle.getBooleanArray("dashboardGrid")?.copyInto(grid)
        bundle.getIntArray("dashboardOrder")?.copyInto(order)
        bundle.getStringArray("dashboardQueries")?.copyInto(queries)
        showSystem = bundle.getBoolean("dashboardSystem")
        apkType = bundle.getInt("dashboardApkType")
        rebuild()
    }

    fun focusSearch() {
        if (page == DashboardPage.SETTINGS) select(DashboardPage.APPS)
        recycler.scrollToPosition(0)
        search?.post {
            search?.requestFocus()
            val keyboard = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            search?.let { keyboard.showSoftInput(it, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    fun voiceQuery(value: String) {
        if (page != DashboardPage.CLONES) select(DashboardPage.CLONES)
        search?.setText(value)
    }

    fun render(next: ScreenState, refreshSettings: Boolean = false) {
        val changed = next.apps != state.apps || next.apks != state.apks || next.archives != state.archives ||
            next.loading != state.loading || next.busy != state.busy
        state = next
        installedApps = next.apps.associateBy { it.packageName }
        progress.visibility = if (next.busy || next.loading) VISIBLE else GONE
        status.text = next.status
        status.visibility = if (next.status.isBlank()) GONE else VISIBLE
        if (changed || refreshSettings || !initialized) {
            initialized = true
            if (search?.hasFocus() != true || refreshSettings) rebuild()
            else displayRows()
        }
    }

    fun updates(): List<SavedApk> = state.apks.filter(::hasUpdate)
        .groupBy { it.packageName }.values.map { group ->
            group.maxBy { state.archives[it.id]?.versionCode ?: 0L }
        }

    private fun perform(command: DashboardAction, item: SavedApk? = null, app: AppEntry? = null) =
        action(command, item, app)

    private fun rebuild() {
        top.removeAllViews()
        top.setPadding(ui.dp(16), 0, ui.dp(8), 0)
        top.addView(ImageView(context).apply {
            setImageResource(R.drawable.dashboard_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LayoutParams(ui.dp(32), ui.dp(32)).apply { marginEnd = ui.dp(9) })
        val title = if (page == DashboardPage.APPS) context.getString(R.string.app_name) else page.label
        top.addView(ui.text(title, 23, bold = true), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        when (page) {
            DashboardPage.APPS -> {
                top.addView(ui.iconButton(Glyph.BELL, "Notificaciones") { perform(DashboardAction.ALERTS) })
                top.addView(ui.iconButton(Glyph.MORE, "Herramientas") { perform(DashboardAction.TOOLS) })
            }
            DashboardPage.CLONES -> top.addView(ui.iconButton(Glyph.INFO, "Ayuda de Mis clones") { perform(DashboardAction.HELP) })
            else -> Unit
        }
        nav.removeAllViews()
        nav.setBackgroundColor(MATIZ_SURFACE)
        DashboardPage.entries.forEach { tab ->
            val selected = page == tab
            nav.addView(ui.column().apply {
                gravity = Gravity.CENTER
                addView(ui.row().apply {
                    gravity = Gravity.CENTER
                    if (selected) background = ui.panel(16, color = ui.activeSurface)
                    addView(ui.icon(tab.icon, 20, if (selected) ui.accent else MATIZ_MUTED))
                }, LayoutParams(ui.dp(46), ui.dp(29)))
                addView(ui.text(tab.label, 11, bold = selected, secondary = !selected).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    if (selected) setTextColor(ui.accent)
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(3) })
                isSelected = selected
                ui.click(this) { select(tab) }
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        header = ui.column()
        search = null
        when (page) {
            DashboardPage.APPS -> applicationsHeader()
            DashboardPage.CLONES -> clonesHeader()
            DashboardPage.APK -> apkHeader()
            DashboardPage.SETTINGS -> settingsHeader()
        }
        gridManager.spanCount = if (grid[page.ordinal] && page != DashboardPage.SETTINGS) 2 else 1
        displayRows()
    }

    private fun applicationsHeader() {
        val count = state.apps.count { showSystem || it.isUserApp }
        header.addView(ui.row().apply {
            addView(ui.column().apply {
                addView(ui.text("Tus aplicaciones", 20, bold = true))
                addView(ui.text("$count aplicaciones", 12, secondary = true), block(4))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.button("Crear clon", Glyph.ADD, active = true, available = !state.busy) {
                perform(DashboardAction.CREATE)
            })
        }, block(4))
        searchBox("Buscar aplicación")
        filtersRow(arrayOf("Todas", "Clonables", "Sistema", "Recientes"))
        header.addView(SwitchCompat(context).apply {
            text = "Mostrar apps del sistema"
            textSize = 12f
            setTextColor(MATIZ_MUTED)
            minimumHeight = ui.dp(40)
            switchPadding = ui.dp(8)
            isChecked = showSystem
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(ui.accent, MATIZ_MUTED))
            trackTintList = ColorStateList(states, intArrayOf(ui.activeSurface, MATIZ_OUTLINE))
            setOnCheckedChangeListener { _, checked -> showSystem = checked; rebuild() }
        }, block(1))
    }

    private fun clonesHeader() {
        val clones = state.apks.filterNot { it.imported }
        val active = clones.count { installed(it) != null && !preferences.paused(it.packageName) }
        val summary = "${clones.size} en la biblioteca · $active activos"
        header.addView(ui.text(summary, 13, secondary = true), block(4))
        libraryActions("Crear clon", Glyph.ADD, DashboardAction.CREATE, DashboardAction.MORE)
        searchBox("Buscar en mis clones", voice = true)
        filtersRow(arrayOf("Todos", "Activos", "Pausados", "Con problemas"))
    }

    private fun apkHeader() {
        val updateCount = updates().size
        val summary = buildList {
            add("${state.apks.size} guardados")
            add(bytes(state.apks.sumOf { it.size }))
            if (updateCount > 0) add("$updateCount para actualizar")
        }.joinToString(" · ")
        header.addView(ui.text(summary, 13, secondary = true), block(4))
        libraryActions("Importar APK", Glyph.DOWNLOAD, DashboardAction.IMPORT, DashboardAction.APK_LIBRARY_MENU)
        searchBox("Buscar por nombre, paquete o versión")
        filtersRow(arrayOf("Todos", "Instalados", "Disponibles", "Actualizaciones", "Favoritos"), showOrigin = true)
    }

    private fun libraryActions(primary: String, icon: Glyph, command: DashboardAction, more: DashboardAction) {
        header.addView(ui.row().apply {
            addView(ui.button(primary, icon, active = true, available = !state.busy) { perform(command) })
            addView(ui.button("Acciones", Glyph.MORE, available = !state.busy) { perform(more) },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
        }, block(8))
    }

    private fun settingsHeader() {
        header.addView(setting("Mi perfil", preferences.profile.ifBlank { "Gestiona tu cuenta y datos" },
            Glyph.PERSON, DashboardAction.PROFILE, profile = true), block(4))
        group("General")
        settingRow("Apariencia", "Color de acento", Glyph.PAINT, DashboardAction.APPEARANCE)
        settingRow("Notificaciones", "Alertas, sonidos y comportamiento", Glyph.BELL, DashboardAction.NOTIFICATIONS)
        settingRow("Idioma", "", Glyph.GLOBE, DashboardAction.LANGUAGE, preferences.locale)
        settingRow("Accesibilidad", "Tamaño de texto, contraste y opciones de uso", Glyph.ACCESS, DashboardAction.ACCESSIBILITY)
        group("Privacidad y seguridad")
        settingRow("Privacidad", "Controla tus datos y la información de la app", Glyph.SHIELD, DashboardAction.PRIVACY)
        settingRow("Seguridad", "Bloqueo de la app, biometría y PIN", Glyph.LOCK, DashboardAction.SECURITY)
        settingRow("Permisos", "Administra los permisos de la aplicación", Glyph.KEY, DashboardAction.PERMISSIONS)
        group("Datos y gestión")
        settingRow("Almacenamiento", "Uso del espacio, caché y datos", Glyph.DISK, DashboardAction.STORAGE,
            bytes(state.apks.sumOf { it.size }))
        settingRow("Copias de seguridad", "Respalda y restaura tu configuración y datos", Glyph.CLOUD, DashboardAction.BACKUP)
        group("Información")
        settingRow("Información de la app", "Versión, novedades, ayuda y contacto", Glyph.INFO,
            DashboardAction.ABOUT, "v${BuildConfig.VERSION_NAME}")
        header.addView(setting("Cerrar sesión", "Salir de tu cuenta en este dispositivo", Glyph.EXIT,
            DashboardAction.SIGN_OUT, alert = true), block(13))
    }

    private fun settingRow(title: String, detail: String, glyph: Glyph, command: DashboardAction, value: String = "") {
        header.addView(setting(title, detail, glyph, command, value), block(3))
    }

    private fun setting(title: String, detail: String, glyph: Glyph, command: DashboardAction,
                        value: String = "", alert: Boolean = false, profile: Boolean = false) = ui.row().apply {
        background = ui.panel(15, alert = alert)
        setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        minimumHeight = ui.dp(if (profile) 60 else 48)
        addView(ui.icon(glyph, if (profile) 27 else 21, if (alert) 0xffffac9a.toInt() else ui.accent))
        addView(ui.column().apply {
            addView(ui.text(title, if (profile) 19 else 14, bold = true))
            if (detail.isNotBlank()) addView(ui.text(detail, 10, secondary = true).apply { maxLines = 2 })
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(10) })
        if (value.isNotBlank()) addView(ui.text(value, 10).apply {
            background = ui.panel(14)
            setPadding(ui.dp(7), ui.dp(4), ui.dp(7), ui.dp(4))
        })
        if (!alert) addView(ui.icon(Glyph.CHEVRON, 16))
        ui.click(this) { perform(command) }
    }

    private fun group(title: String) {
        header.addView(ui.text(title, 14, bold = true), block(16))
    }

    private fun searchBox(hint: String, voice: Boolean = false) {
        header.addView(ui.row().apply {
            background = ui.panel(12, color = MATIZ_SOFT)
            setPadding(ui.dp(12), 0, ui.dp(5), 0)
            addView(ui.icon(Glyph.SEARCH, 19))
            addView(EditText(context).apply {
                search = this
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(ui.dp(9), 0, 0, 0)
                setTextColor(MATIZ_INK)
                setHintTextColor(MATIZ_MUTED)
                textSize = 13f
                this.hint = hint
                setText(queries[page.ordinal])
                addTextChangedListener { queries[page.ordinal] = it.toString(); displayRows() }
            }, LayoutParams(0, ui.dp(46), 1f))
            if (voice) addView(ui.iconButton(Glyph.MIC, "Buscar por voz") { perform(DashboardAction.VOICE) })
        }, block(8))
    }

    private fun filtersRow(options: Array<String>, showOrigin: Boolean = false) {
        header.addView(ui.row().apply {
            val current = filters[page.ordinal]
            addView(ui.button(options[current], Glyph.FILTER) {
                choose("Mostrar", options, current) { filters[page.ordinal] = it; rebuild() }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (showOrigin) {
                val origins = arrayOf("Todos los orígenes", "Clones", "Importados")
                addView(ui.iconButton(Glyph.BOX, "Origen: ${origins[apkType]}") {
                    choose("Origen del APK", origins, apkType) { apkType = it; rebuild() }
                })
            }
            val orders = arrayOf("Nombre (A–Z)", "Nombre (Z–A)", "Más recientes", "Tamaño")
            addView(ui.iconButton(Glyph.SORT, "Ordenar: ${orders[order[page.ordinal]]}") {
                choose("Ordenar por", orders, order[page.ordinal]) { order[page.ordinal] = it; rebuild() }
            })
            addView(viewToggle())
        }, block(3))
    }

    private fun viewToggle() = ui.row().apply {
        val showingGrid = grid[page.ordinal]
        listOf(Glyph.LIST to "Vista de lista", Glyph.APPS to "Vista de cuadrícula").forEachIndexed { index, (glyph, label) ->
            val selected = showingGrid == (index == 1)
            addView(ui.iconButton(glyph, label) {
                grid[page.ordinal] = index == 1
                rebuild()
            }.apply {
                isSelected = selected
                if (selected) background = ui.panel(10, color = ui.activeSurface)
            })
        }
    }

    private fun choose(title: String, options: Array<String>, current: Int, picked: (Int) -> Unit) {
        matizDialog(context, title)
            .setSingleChoiceItems(options, current) { dialog, index -> dialog.dismiss(); picked(index) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun displayRows() {
        val content = mutableListOf<Row>(Row.Header(header))
        val query = queries[page.ordinal].trim()
        val selected = filters[page.ordinal]
        val sort = order[page.ordinal]
        val collator = Collator.getInstance(if (preferences.locale == "Español (España)") Locale.forLanguageTag("es-ES") else Locale.forLanguageTag("es-PE"))
        if (page == DashboardPage.APPS) {
            val apps = visibleApps().filter { matches(query, it.appName, it.packageName, it.versionName) }
            val sorted = when {
                sort == 1 -> apps.sortedWith { a, b -> collator.compare(b.appName, a.appName) }
                sort == 2 || selected == 3 -> apps.sortedByDescending { it.lastUpdated }
                sort == 3 -> apps.sortedByDescending { it.size }
                else -> apps.sortedWith { a, b -> collator.compare(a.appName, b.appName) }
            }
            content += sorted.map { Row.Entry("app:${it.packageName}", app = it, busy = state.busy, grid = grid[page.ordinal]) }
        } else if (page == DashboardPage.CLONES || page == DashboardPage.APK) {
            val items = state.apks.filter { item ->
                matches(query, item.label, item.packageName, state.archives[item.id]?.version.orEmpty()) &&
                    if (page == DashboardPage.CLONES) !item.imported && when (selected) {
                        1 -> installed(item) != null && !preferences.paused(item.packageName)
                        2 -> preferences.paused(item.packageName)
                        3 -> hasProblem(item)
                        else -> true
                    } else (apkType == 0 || item.imported == (apkType == 2)) && when (selected) {
                        1 -> installed(item) != null
                        2 -> installed(item) == null
                        3 -> hasUpdate(item)
                        4 -> preferences.favorite(item.packageName)
                        else -> true
                    }
            }
            val sorted = when (sort) {
                1 -> items.sortedWith { a, b -> collator.compare(b.label, a.label) }
                2 -> items.sortedByDescending { it.createdAt }
                3 -> items.sortedByDescending { it.size }
                else -> items.sortedWith { a, b -> collator.compare(a.label, b.label) }
            }
            fun entry(item: SavedApk) = Row.Entry("${page.name}:${item.id}", item = item, app = installed(item),
                version = state.archives[item.id]?.version.orEmpty(), clone = page == DashboardPage.CLONES,
                paused = preferences.paused(item.packageName), update = hasUpdate(item), problem = hasProblem(item),
                busy = state.busy, favorite = preferences.favorite(item.packageName), grid = grid[page.ordinal])
            if (page == DashboardPage.APK) {
                val installed = sorted.filter { installed(it) != null }
                val available = sorted.filter { installed(it) == null }
                if (installed.isNotEmpty()) {
                    content += Row.Group("installed", "Instalados (${installed.size})")
                    content += installed.map(::entry)
                }
                if (available.isNotEmpty()) {
                    content += Row.Group("available", "Disponibles (${available.size})")
                    content += available.map(::entry)
                }
            } else content += sorted.map(::entry)
        }
        if (content.size == 1 && page != DashboardPage.SETTINGS && !state.loading) {
            val message = when {
                query.isNotBlank() -> "Sin coincidencias"
                page == DashboardPage.APPS -> "No hay aplicaciones para este filtro"
                page == DashboardPage.CLONES -> "No hay clones para este filtro"
                else -> "No hay APK para este filtro"
            }
            content += Row.Group("empty", message)
        }
        if (page == DashboardPage.CLONES) {
            val clones = state.apks.filterNot { it.imported }
            val total = context.filesDir.totalSpace.coerceAtLeast(1L)
            val used = clones.sumOf { it.size }
            content += Row.Footer(bytes(used), bytes(total), (100.0 * used / total).coerceIn(0.0, 100.0))
        }
        rows.submitList(content)
    }

    private fun visibleApps(): List<AppEntry> = state.apps.filter { app ->
        when (filters[DashboardPage.APPS.ordinal]) {
            1 -> app.isUserApp && app.sourceDir.isNotBlank()
            2 -> !app.isUserApp
            3 -> (showSystem || app.isUserApp) && app.lastUpdated >= System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
            else -> showSystem || app.isUserApp
        }
    }

    private fun matches(query: String, vararg fields: String) = fields.any { it.contains(query, ignoreCase = true) }
    private fun installed(item: SavedApk) = if (item.packageName == context.packageName) self else installedApps[item.packageName]
    private fun hasProblem(item: SavedApk) = state.archives[item.id]?.versionCode == null
    private fun hasUpdate(item: SavedApk): Boolean {
        val current = installed(item) ?: return false
        val version = state.archives[item.id]?.versionCode ?: return false
        return version > current.versionCode
    }
    private fun bytes(value: Long) = Formatter.formatShortFileSize(context, value)
    private fun block(top: Int) = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
        topMargin = ui.dp(top)
    }
    private sealed interface Row {
        val key: String
        data class Header(val view: View) : Row { override val key = "header" }
        data class Group(override val key: String, val title: String) : Row
        data class Footer(val used: String, val total: String, val percent: Double) : Row { override val key = "footer" }
        data class Entry(override val key: String, val item: SavedApk? = null, val app: AppEntry? = null,
                         val version: String = "", val clone: Boolean = false, val paused: Boolean = false,
                         val update: Boolean = false, val problem: Boolean = false, val busy: Boolean = false,
                         val favorite: Boolean = false, val grid: Boolean = false) : Row
    }

    private inner class DashboardAdapter : ListAdapter<Row, RowHolder>(object : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: Row, newItem: Row) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
            val container = ui.column().apply {
                layoutParams = RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            return RowHolder(container)
        }
        override fun onBindViewHolder(holder: RowHolder, position: Int) = holder.bind(getItem(position))
        override fun onViewRecycled(holder: RowHolder) { holder.iconJob?.cancel(); super.onViewRecycled(holder) }
    }

    private inner class RowHolder(private val container: LinearLayout) : RecyclerView.ViewHolder(container) {
        var iconJob: Job? = null
        fun bind(row: Row) {
            iconJob?.cancel()
            container.removeAllViews()
            container.setPadding(0, 0, 0, 0)
            when (row) {
                is Row.Header -> {
                    (row.view.parent as? ViewGroup)?.removeView(row.view)
                    container.addView(row.view)
                }
                is Row.Group -> container.addView(ui.text(row.title, 15, bold = true), block(12))
                is Row.Entry -> {
                    if (row.grid) container.setPadding(ui.dp(2), 0, ui.dp(2), 0)
                    container.addView(card(row), block(5))
                }
                is Row.Footer -> container.addView(footer(row), block(10))
            }
        }

        private fun card(row: Row.Entry): View {
            val item = row.item
            val app = row.app
            val title = item?.label ?: app?.appName.orEmpty()
            val pkg = item?.packageName ?: app?.packageName.orEmpty()
            val version = if (item == null) app?.versionName.orEmpty() else row.version
            val primary = primaryAction(row)
            return ui.column().apply {
                background = ui.panel()
                setPadding(ui.dp(10), ui.dp(5), ui.dp(4), ui.dp(5))
                addView(ui.row().apply {
                    val image = ImageView(context).apply {
                        if (item != null) id = R.id.apkIcon
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageResource(R.drawable.ic_apps)
                    }
                    addView(image, LayoutParams(ui.dp(35), ui.dp(35)))
                    iconJob = scope.launch {
                        val icon = if (item == null && app != null) AppIcons.load(context, app.packageName)
                        else item?.let { AppIcons.archive(context, library.file(it)) }
                        icon?.let(image::setImageDrawable)
                    }
                    addView(ui.column().apply {
                        addView(ui.text(title, 14, bold = true).singleLine())
                        addView(ui.text(pkg, 10, secondary = true).singleLine(), block(3))
                        val metadata = buildList {
                            if (version.isNotBlank()) add("v$version")
                            if (item != null) add(bytes(item.size))
                            if (row.paused && row.clone) add("Pausado")
                            if (row.problem) add("Con problemas")
                        }.joinToString(" · ")
                        if (metadata.isNotBlank()) addView(ui.text(metadata, 10, secondary = true).singleLine(), block(2))
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(8) })
                    if (row.favorite && !row.grid) addView(ui.icon(Glyph.STAR, 13, ui.accent))
                    if (!row.grid) addView(primary)
                    addView(ui.iconButton(Glyph.MORE, "Opciones de $title") {
                        when {
                            item == null -> perform(DashboardAction.APP_MENU, app = app)
                            row.clone -> perform(DashboardAction.CLONE_MENU, item)
                            else -> perform(DashboardAction.APK_MENU, item)
                        }
                    }, LayoutParams(ui.dp(40), ui.dp(48)))
                })
                if (row.grid) addView(primary, block(4))
            }
        }

        private fun TextView.singleLine() = apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        private fun primaryAction(row: Row.Entry): View {
            val (label, glyph, command) = when {
                row.item == null -> Triple("Clonar", Glyph.COPY, DashboardAction.CLONE)
                row.problem -> Triple("Revisar", Glyph.INFO, DashboardAction.DETAILS)
                row.clone && row.app != null -> Triple("Abrir", Glyph.PLAY, DashboardAction.OPEN_CLONE)
                row.update -> Triple("Actualizar", Glyph.REFRESH, DashboardAction.INSTALL)
                row.app != null -> Triple("Reinstalar", Glyph.REFRESH, DashboardAction.INSTALL)
                else -> Triple("Instalar", Glyph.DOWNLOAD, DashboardAction.INSTALL)
            }
            return ui.button(label, glyph, active = command == DashboardAction.INSTALL, available = !row.busy) {
                perform(command, row.item, row.app)
            }.apply { minimumHeight = ui.dp(44) }
        }

        private fun footer(row: Row.Footer): View = ui.row().apply {
            addView(ui.column().apply {
                background = ui.panel(13)
                setPadding(ui.dp(7), ui.dp(6), ui.dp(7), ui.dp(5))
                addView(ui.row().apply {
                    addView(ui.icon(Glyph.DISK, 20, ui.accent))
                    addView(ui.column().apply {
                        addView(ui.text("Almacenamiento de clones", 11, bold = true))
                        addView(ui.text("${row.used} de ${row.total}", 9, secondary = true))
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(5) })
                })
                addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000
                    progress = (row.percent * 10).toInt()
                    progressTintList = android.content.res.ColorStateList.valueOf(ui.accent)
                    contentDescription = "${String.format(Locale.getDefault(), "%.1f", row.percent)} % usado"
                }, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(6)).apply { topMargin = ui.dp(4) })
                ui.click(this) { perform(DashboardAction.CLONE_STORAGE) }
            }, LayoutParams(0, ui.dp(57), 1f))
            addView(ui.row().apply {
                background = ui.panel(13)
                setPadding(ui.dp(7), ui.dp(5), ui.dp(5), ui.dp(5))
                addView(ui.icon(Glyph.SETTINGS, 23))
                addView(ui.column().apply {
                    addView(ui.text("Configuración de clonación", 11, bold = true))
                    addView(ui.text("Permisos, instalación, notificaciones y compatibilidad", 9, secondary = true).apply { maxLines = 2 })
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(5) })
                addView(ui.icon(Glyph.CHEVRON, 13))
                ui.click(this) { perform(DashboardAction.CLONE_SETTINGS) }
            }, LayoutParams(0, ui.dp(57), 1f).apply { marginStart = ui.dp(5) })
        }
    }
}
