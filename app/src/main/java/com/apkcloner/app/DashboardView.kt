package com.apkcloner.app

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
    CREATE, TOOLS, ALERTS, MORE, HELP, VOICE, APP_MENU, CLONE, CLONE_MENU, DUPLICATE, MANAGE,
    CACHE, CLONE_STORAGE, CLONE_SETTINGS, OPEN_CLONE, IMPORT, EXPORT_ALL, INSTALL_FILE, UPDATE_ALL,
    SHARE_ALL, CLEAN_APKS, INSTALL, SHARE, UNINSTALL, DETAILS, PERMISSIONS, STORAGE, EXPORT, APK_MENU,
    PROFILE, APPEARANCE, NOTIFICATIONS, LANGUAGE, ACCESSIBILITY, PRIVACY, SECURITY, BACKUP, ABOUT, SIGN_OUT
}

internal class DashboardView(
    context: Context,
    private val preferences: DashboardPreferences,
    private val scope: CoroutineScope,
    private val library: CloneLibrary,
    private val action: (DashboardAction, SavedApk?, AppEntry?) -> Unit
) : LinearLayout(context) {
    private val ui = NeonUi(context, preferences)
    private val top = FrameLayout(context)
    private val nav = ui.row()
    private val status = ui.text("", 11, secondary = true)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.accent)
    }
    private val recycler = RecyclerView(context).apply {
        id = R.id.recycler
        clipToPadding = false
        setPadding(ui.dp(10), 0, ui.dp(10), ui.dp(6))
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
        AppEntry("APK Cloner", info.packageName, info.versionName.orEmpty(), true, null,
            app.sourceDir, app.splitSourceDirs, PackageInfoCompat.getLongVersionCode(info), info.lastUpdateTime)
    }
    private var search: EditText? = null
    private var header = ui.column()
    private var initialized = false

    init {
        orientation = VERTICAL
        setBackgroundColor(NEON_BACKGROUND)
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(53)))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(2)))
        addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(status.apply {
            setPadding(ui.dp(13), ui.dp(4), ui.dp(13), ui.dp(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(nav, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(62)).apply {
            marginStart = ui.dp(8); marginEnd = ui.dp(8); bottomMargin = ui.dp(5)
        })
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
        top.addView(NeonBackdrop(context, ui.accent, page == DashboardPage.SETTINGS),
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        top.addView(ui.row().apply {
            setPadding(ui.dp(9), 0, ui.dp(6), 0)
            if (page == DashboardPage.CLONES || page == DashboardPage.SETTINGS) {
                addView(ui.iconButton(Glyph.BACK, "Volver a Aplicaciones") { select(DashboardPage.APPS) })
            }
            if (page != DashboardPage.SETTINGS) addView(ImageView(context).apply {
                setImageResource(if (page == DashboardPage.CLONES) R.drawable.dashboard_clones else R.drawable.dashboard_brand)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(5) }
            })
            val title = when (page) {
                DashboardPage.APPS, DashboardPage.APK -> brand("APK Cloner", "Cloner")
                DashboardPage.CLONES -> brand("Mis clones", "clones")
                DashboardPage.SETTINGS -> "Ajustes"
            }
            val subtitle = when (page) {
                DashboardPage.CLONES -> "Gestiona tus aplicaciones clonadas"
                DashboardPage.SETTINGS -> "Configura y personaliza la aplicación"
                else -> "ESPACIO PERSONAL"
            }
            addView(ui.column().apply {
                addView(ui.text(title, 23, bold = true))
                addView(ui.text(subtitle, 10, secondary = true).apply { maxLines = 1 })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (page == DashboardPage.SETTINGS) {
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.dashboard_brand)
                    layoutParams = LayoutParams(ui.dp(26), ui.dp(26))
                })
                addView(ui.text(brand("APK Cloner", "Cloner"), 12, bold = true))
            } else if (page == DashboardPage.CLONES) {
                addView(ui.iconButton(Glyph.INFO, "Ayuda de Mis clones") { perform(DashboardAction.HELP) })
                addView(ui.iconButton(Glyph.MORE, "Más opciones") { perform(DashboardAction.MORE) })
            } else {
                addView(ui.iconButton(Glyph.SEARCH, "Buscar") { focusSearch() })
                addView(ui.iconButton(Glyph.BELL, "Notificaciones") { perform(DashboardAction.ALERTS) })
                addView(ui.iconButton(Glyph.MORE, "Más opciones") { perform(DashboardAction.MORE) })
            }
        }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        nav.removeAllViews()
        nav.visibility = if (page == DashboardPage.SETTINGS) GONE else VISIBLE
        nav.background = ui.panel(23)
        nav.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
        DashboardPage.entries.forEach { tab ->
            nav.addView(ui.button(tab.label, tab.icon, active = tab == page, vertical = true) { select(tab) }.apply {
                if (tab != page) background = null
                isSelected = page == tab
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
        hero("Una app. Más posibilidades.", "Tus clones, con nombre propio.",
            listOf(Metric(Glyph.APPS, state.apps.count { showSystem || it.isUserApp }.toString(), "Aplicaciones"),
                Metric(Glyph.BOX, state.apks.size.toString(), "APK guardados")))
        shortcuts(
            Shortcut("Clonar app", Glyph.ADD, DashboardAction.CREATE),
            Shortcut("Mis clones", Glyph.COPY) { select(DashboardPage.CLONES) },
            Shortcut("Mis APK", Glyph.DOWNLOAD) { select(DashboardPage.APK) },
            Shortcut("Herramientas", Glyph.TOOLS, DashboardAction.TOOLS)
        )
        header.addView(ui.row().apply {
            addView(titleBlock("Tus aplicaciones", "Elige una app. Dale su propio espacio."),
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(viewToggle())
        }, block(10))
        searchBox("Buscar una aplicación...")
        val count = if (showSystem || filters[page.ordinal] == 2) state.apps.size else state.apps.count { it.isUserApp }
        chips(listOf("Todas ($count)" to Glyph.APPS, "Clonables" to Glyph.COPY,
            "Sistema" to Glyph.ANDROID, "Recientes" to Glyph.CLOCK))
        header.addView(ui.row().apply {
            addView(sortButton())
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(SwitchCompat(context).apply {
                text = "Mostrar apps del sistema"
                textSize = 10f
                setTextColor(NEON_MUTED)
                switchPadding = ui.dp(4)
                isChecked = showSystem
                setOnCheckedChangeListener { _, checked -> showSystem = checked; rebuild() }
            })
        }, block(3))
    }

    private fun clonesHeader() {
        val clones = state.apks.filterNot { it.imported }
        hero("Tus aplicaciones clonadas", "Crea, administra y personaliza todos tus clones.",
            listOf(Metric(Glyph.COPY, clones.count { installed(it) != null && !preferences.paused(it.packageName) }.toString(), "Clones activos"),
                Metric(Glyph.PAUSE, clones.count { preferences.paused(it.packageName) }.toString(), "Pausados"),
                Metric(Glyph.DISK, bytes(clones.sumOf { it.size }), "Uso total")), R.drawable.dashboard_clones)
        shortcuts(
            Shortcut("Crear clon", Glyph.ADD, DashboardAction.CREATE, true),
            Shortcut("Duplicar", Glyph.COPY, DashboardAction.DUPLICATE),
            Shortcut("Administrar", Glyph.SLIDERS, DashboardAction.MANAGE),
            Shortcut("Limpiar caché", Glyph.BROOM, DashboardAction.CACHE),
            Shortcut("Más opciones", Glyph.APPS, DashboardAction.MORE)
        )
        searchBox("Buscar en mis clones...", voice = true)
        chips(listOf("Todos (${clones.size})" to Glyph.APPS,
            "Activos (${clones.count { installed(it) != null && !preferences.paused(it.packageName) }})" to Glyph.PLAY,
            "Pausados (${clones.count { preferences.paused(it.packageName) }})" to Glyph.PAUSE,
            "Con problemas (${clones.count(::hasProblem)})" to Glyph.WARNING))
        header.addView(ui.row().apply {
            addView(sortButton())
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(viewToggle())
        }, block(3))
    }

    private fun apkHeader() {
        header.addView(ui.row().apply {
            addView(ImageView(context).apply { setImageResource(R.drawable.dashboard_apk) }, LayoutParams(ui.dp(67), ui.dp(57)))
            addView(titleBlock("Mis APK", "Gestiona, instala, comparte y respalda tus archivos APK."), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(13) })
        }, block(4))
        header.addView(metrics(listOf(Metric(Glyph.BOX, state.apks.size.toString(), "APK guardados"),
            Metric(Glyph.ANDROID, state.apps.size.toString(), "Apps instaladas"),
            Metric(Glyph.REFRESH, updates().size.toString(), "Actualizaciones"),
            Metric(Glyph.DISK, bytes(state.apks.sumOf { it.size }), "Uso en APK")), individual = true), block(9))
        shortcuts(
            Shortcut("Importar APK", Glyph.DOWNLOAD, DashboardAction.IMPORT),
            Shortcut("Exportar APK", Glyph.UPLOAD, DashboardAction.EXPORT_ALL),
            Shortcut("Instalar APK", Glyph.ANDROID, DashboardAction.INSTALL_FILE),
            Shortcut("Actualizar todo", Glyph.REFRESH, DashboardAction.UPDATE_ALL),
            Shortcut("Compartir", Glyph.SHARE, DashboardAction.SHARE_ALL),
            Shortcut("Limpiar APK", Glyph.TRASH, DashboardAction.CLEAN_APKS)
        )
        searchBox("Buscar APK (nombre, paquete o versión)...", display = true)
        chips(listOf("Todos (${state.apks.size})" to Glyph.APPS, "Instalados" to Glyph.ANDROID,
            "Disponibles" to Glyph.DOWNLOAD, "Actualizaciones" to Glyph.REFRESH, "Favoritos" to Glyph.STAR))
        header.addView(ui.row().apply {
            addView(sortButton())
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(ui.text("Filtrar: ", 10, secondary = true))
            val options = arrayOf("Todos", "Clones", "Importados")
            addView(ui.button(options[apkType], Glyph.FILTER) {
                choose("Filtrar APK", options, apkType) { apkType = it; rebuild() }
            })
        }, block(3))
    }

    private fun settingsHeader() {
        header.addView(setting("Mi perfil", preferences.profile.ifBlank { "Gestiona tu cuenta y datos" },
            Glyph.PERSON, DashboardAction.PROFILE, profile = true), block(4))
        group("General")
        settingRow("Apariencia", "Tema, color, modo oscuro y estilo", Glyph.PAINT, DashboardAction.APPEARANCE)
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
        header.addView(setting(title, detail, glyph, command, value), block(5))
    }

    private fun setting(title: String, detail: String, glyph: Glyph, command: DashboardAction,
                        value: String = "", alert: Boolean = false, profile: Boolean = false) = ui.row().apply {
        background = ui.panel(15, alert = alert)
        setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        minimumHeight = ui.dp(if (profile) 72 else 44)
        addView(ui.row().apply {
            gravity = Gravity.CENTER
            background = ui.panel(12, active = !alert, alert = alert)
            addView(ui.icon(glyph, if (profile) 32 else 23))
        }, LayoutParams(ui.dp(if (profile) 52 else 40), ui.dp(if (profile) 52 else 32)))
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
        header.addView(titleBlock(title, ""), block(13))
    }

    private fun hero(title: String, subtitle: String, data: List<Metric>, art: Int = R.drawable.dashboard_brand) {
        header.addView(FrameLayout(context).apply {
            background = ui.panel(17)
            addView(NeonBackdrop(context, ui.accent), FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(ui.row().apply {
                setPadding(ui.dp(13), ui.dp(10), ui.dp(9), ui.dp(10))
                addView(ui.column().apply {
                    addView(ui.text(title, 19, bold = true))
                    addView(ui.text(subtitle, 12, secondary = true), block(3))
                    addView(metrics(data), block(8))
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageView(context).apply {
                    setImageResource(art)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LayoutParams(ui.dp(83), ui.dp(80)))
            }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }, block(4))
    }

    private data class Metric(val glyph: Glyph, val value: String, val label: String)

    private fun metrics(items: List<Metric>, individual: Boolean = false) = ui.row().apply {
        if (!individual) background = ui.panel(10)
        items.forEachIndexed { index, data ->
            addView(ui.row().apply {
                if (individual) background = ui.panel(11)
                setPadding(ui.dp(5), ui.dp(5), ui.dp(4), ui.dp(5))
                addView(ui.icon(data.glyph, if (individual) 19 else 17, ui.accent))
                addView(ui.column().apply {
                    addView(ui.text(data.value, 14, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(ui.text(data.label, 9, secondary = true).apply { maxLines = 2 })
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(4) })
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                if (individual && index > 0) marginStart = ui.dp(5)
            })
        }
    }

    private data class Shortcut(val title: String, val icon: Glyph, val command: DashboardAction? = null,
                                val selected: Boolean = false, val select: (() -> Unit)? = null)

    private fun shortcuts(vararg shortcuts: Shortcut) {
        header.addView(ui.row().apply {
            shortcuts.forEachIndexed { index, shortcut ->
                addView(ui.button(shortcut.title, shortcut.icon, shortcut.selected, vertical = true,
                    available = !state.busy || shortcut.command == null) {
                    shortcut.select?.invoke() ?: shortcut.command?.let { perform(it) }
                }, LayoutParams(0, ui.dp(55), 1f).apply { if (index > 0) marginStart = ui.dp(5) })
            }
        }, block(9))
    }

    private fun searchBox(hint: String, voice: Boolean = false, display: Boolean = false) {
        header.addView(ui.row().apply {
            addView(ui.row().apply {
                background = ui.panel(20)
                setPadding(ui.dp(10), 0, ui.dp(6), 0)
                addView(ui.icon(Glyph.SEARCH, 20))
                addView(EditText(context).apply {
                    search = this
                    setSingleLine()
                    inputType = InputType.TYPE_CLASS_TEXT
                    setBackgroundColor(Color.TRANSPARENT)
                    setPadding(ui.dp(7), 0, 0, 0)
                    setTextColor(NEON_INK)
                    setHintTextColor(NEON_MUTED)
                    textSize = 13f
                    this.hint = hint
                    setText(queries[page.ordinal])
                    addTextChangedListener { queries[page.ordinal] = it.toString(); displayRows() }
                }, LayoutParams(0, ui.dp(36), 1f))
                if (voice) addView(ui.iconButton(Glyph.MIC, "Buscar por voz") { perform(DashboardAction.VOICE) })
            }, LayoutParams(0, ui.dp(36), 1f))
            if (display) addView(viewToggle(), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = ui.dp(6)
            })
        }, block(8))
    }

    private fun titleBlock(title: String, subtitle: String) = ui.row().apply {
        addView(View(context).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ui.accent, 0xff0069d4.toInt())).apply { cornerRadius = ui.dp(3).toFloat() }
        }, LayoutParams(ui.dp(4), ui.dp(if (subtitle.isBlank()) 15 else 22)).apply { marginEnd = ui.dp(7) })
        addView(ui.column().apply {
            addView(ui.text(title, if (subtitle.isBlank()) 17 else 21, bold = true))
            if (subtitle.isNotBlank()) addView(ui.text(subtitle, 11, secondary = true), block(3))
        })
    }

    private fun chips(items: List<Pair<String, Glyph>>) {
        header.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(ui.row().apply {
                items.forEachIndexed { index, (label, glyph) ->
                    addView(ui.button(label, glyph, active = filters[page.ordinal] == index) {
                        filters[page.ordinal] = index
                        rebuild()
                    }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(31), 1f).apply {
                        if (index > 0) marginStart = ui.dp(5)
                    })
                }
            })
        }, block(7))
    }

    private fun sortButton(): View {
        val options = arrayOf("Nombre (A–Z)", "Nombre (Z–A)", "Más recientes", "Tamaño")
        return ui.row().apply {
            addView(ui.text("Ordenar por: ", 10, secondary = true))
            addView(ui.button(options[order[page.ordinal]], Glyph.SORT) {
                choose("Ordenar por", options, order[page.ordinal]) { order[page.ordinal] = it; rebuild() }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(30)))
        }
    }

    private fun viewToggle() = ui.row().apply {
        background = ui.panel(13)
        val showingGrid = grid[page.ordinal]
        addView(ui.button("", Glyph.LIST, active = !showingGrid) {
            grid[page.ordinal] = false
            rebuild()
        }.apply { contentDescription = "Vista de lista" }, LayoutParams(ui.dp(34), ui.dp(28)))
        addView(ui.button("", Glyph.APPS, active = showingGrid) {
            grid[page.ordinal] = true
            rebuild()
        }.apply { contentDescription = "Vista de cuadrícula" }, LayoutParams(ui.dp(34), ui.dp(28)))
    }

    private fun choose(title: String, options: Array<String>, current: Int, picked: (Int) -> Unit) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(context).setTitle(title)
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
                    content += Row.Group("APK Instalados (${installed.size})", "Aplicaciones instaladas desde un archivo APK.", Glyph.ANDROID)
                    content += installed.map(::entry)
                }
                if (available.isNotEmpty()) {
                    content += Row.Group("APK Disponibles (${available.size})", "Archivos APK listos para instalar.", Glyph.FOLDER)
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
            content += Row.Group(message, "", Glyph.SEARCH)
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
    private fun brand(label: String, mark: String) = SpannableString(label).apply {
        val start = label.indexOf(mark)
        setSpan(ForegroundColorSpan(0xff098bf8.toInt()), start, start + mark.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private sealed interface Row {
        val key: String
        data class Header(val view: View) : Row { override val key = "header" }
        data class Group(val title: String, val detail: String, val glyph: Glyph) : Row { override val key = "group:$glyph" }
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
                is Row.Group -> container.addView(ui.row().apply {
                    addView(ui.icon(row.glyph, 26, ui.accent))
                    addView(ui.column().apply {
                        addView(ui.text(row.title, 16, bold = true))
                        if (row.detail.isNotBlank()) addView(ui.text(row.detail, 10, secondary = true))
                    }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
                }, block(10))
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
            return ui.column().apply {
                background = ui.panel(13)
                setPadding(ui.dp(8), ui.dp(5), ui.dp(5), ui.dp(5))
                addView(ui.row().apply {
                    val image = ImageView(context).apply {
                        if (item != null) id = R.id.apkIcon
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageResource(R.drawable.ic_apps)
                    }
                    addView(image, LayoutParams(ui.dp(34), ui.dp(34)))
                    iconJob = scope.launch {
                        val icon = if (item == null && app != null) AppIcons.load(context, app.packageName)
                        else item?.let { AppIcons.archive(context, library.file(it)) }
                        icon?.let(image::setImageDrawable)
                    }
                    addView(ui.column().apply {
                        addView(ui.text(title, 13, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        val metadata = buildList {
                            add(pkg)
                            if (version.isNotBlank() && (!row.clone || row.grid)) add("v$version")
                            if (item != null && !row.clone) add(bytes(item.size))
                        }.joinToString(" · ")
                        addView(ui.text(metadata, 10, secondary = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, block(3))
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(7) })
                    if (!row.grid) {
                        if (item == null && app != null) addView(ui.button("Clonar", Glyph.COPY, active = true, available = !row.busy) {
                            perform(DashboardAction.CLONE, app = app)
                        }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(31)))
                        if (item != null) addView(badge(row), LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(26)))
                        if (item != null && row.clone) addView(ui.column().apply {
                            addView(ui.text(bytes(item.size), 10, secondary = true))
                            if (version.isNotBlank()) addView(ui.text("v$version", 9, secondary = true))
                        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
                        if (item != null && !row.clone && row.favorite) addView(ui.icon(Glyph.STAR, 14, ui.accent))
                    }
                    addView(ui.iconButton(Glyph.MORE, "Opciones de $title") {
                        when {
                            item == null -> perform(DashboardAction.APP_MENU, app = app)
                            row.clone -> perform(DashboardAction.CLONE_MENU, item)
                            else -> perform(DashboardAction.APK_MENU, item)
                        }
                    }, LayoutParams(ui.dp(27), ui.dp(34)))
                })
                if (item != null && !row.clone) addView(apkActions(row, item), block(4))
                if (row.clone && item != null && row.grid) addView(ui.row().apply {
                    addView(badge(row), LayoutParams(0, ui.dp(29), 1f))
                    addView(ui.text(bytes(item.size), 10, secondary = true).apply { setPadding(ui.dp(5), 0, 0, 0) })
                }, block(4))
                if (row.grid && item == null && app != null) addView(ui.button("Clonar", Glyph.COPY, active = true, available = !row.busy) {
                    perform(DashboardAction.CLONE, app = app)
                }, block(4))
            }
        }

        private fun badge(row: Row.Entry): View {
            val item = requireNotNull(row.item)
            val (label, glyph) = when {
                row.problem -> "Con problemas" to Glyph.WARNING
                row.paused && row.clone -> "Pausado" to Glyph.PAUSE
                row.clone && row.app != null -> "Activo" to Glyph.PLAY
                row.clone -> "Disponible" to Glyph.DOWNLOAD
                row.update -> "Actualización" to Glyph.REFRESH
                row.app != null -> "Instalada" to Glyph.CHECK
                else -> "No instalada" to Glyph.DOWNLOAD
            }
            return ui.button(label, glyph, active = row.app != null && !row.paused, available = !row.busy) {
                if (row.clone && row.app != null) perform(DashboardAction.OPEN_CLONE, item)
                else if (row.update || row.app == null) perform(DashboardAction.INSTALL, item)
                else perform(DashboardAction.DETAILS, item)
            }
        }

        private fun apkActions(row: Row.Entry, item: SavedApk) = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(ui.row().apply {
                fun add(label: String, icon: Glyph, command: DashboardAction, primary: Boolean = false) {
                    addView(ui.button(label, icon, active = primary, available = !row.busy) { perform(command, item) },
                        LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(27)).apply { marginEnd = ui.dp(4) })
                }
                add(if (row.update) "Actualizar" else if (row.app != null) "Reinstalar" else "Instalar",
                    if (row.app != null) Glyph.REFRESH else Glyph.DOWNLOAD, DashboardAction.INSTALL, true)
                add("Compartir", Glyph.SHARE, DashboardAction.SHARE)
                if (row.app != null) add("Desinstalar", Glyph.TRASH, DashboardAction.UNINSTALL)
                add("Detalles", Glyph.INFO, DashboardAction.DETAILS)
                add("Permisos", Glyph.SHIELD, DashboardAction.PERMISSIONS)
                add("Almacenamiento", Glyph.DISK, DashboardAction.STORAGE)
                if (row.app == null) add("Exportar", Glyph.UPLOAD, DashboardAction.EXPORT)
            })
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
