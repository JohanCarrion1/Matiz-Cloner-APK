package com.apkcloner.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.DataInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

class DashboardPreferences(context: Context) {
    internal companion object {
        val accents = listOf("Cobre", "Arena", "Arcilla")
    }

    private val settings = context.getSharedPreferences("dashboard", Context.MODE_PRIVATE)

    var profile: String
        get() = settings.getString("profile", "").orEmpty()
        set(value) { settings.edit().putString("profile", value).apply() }
    var largeText: Boolean
        get() = settings.getBoolean("largeText", false)
        set(value) { settings.edit().putBoolean("largeText", value).apply() }
    var highContrast: Boolean
        get() = settings.getBoolean("highContrast", false)
        set(value) { settings.edit().putBoolean("highContrast", value).apply() }
    var colors: String
        get() = settings.getString("colors", null)?.takeIf { it in accents } ?: accents.first()
        set(value) { settings.edit().putString("colors", value).apply() }
    var locale: String
        get() = settings.getString("locale", "Español (Perú)").orEmpty()
        set(value) { settings.edit().putString("locale", value).apply() }
    var notifications: Boolean
        get() = settings.getBoolean("notifications", true)
        set(value) { settings.edit().putBoolean("notifications", value).apply() }
    var lock: Boolean
        get() = settings.getBoolean("lock", false)
        set(value) { settings.edit().putBoolean("lock", value).apply() }
    var adaptCode: Boolean
        get() = settings.getBoolean("adaptCode", true)
        set(value) { settings.edit().putBoolean("adaptCode", value).apply() }

    fun favorite(packageName: String) = packageName in packages("favorites")
    fun paused(packageName: String) = packageName in packages("paused")
    fun toggleFavorite(packageName: String) = toggle("favorites", packageName)
    fun togglePaused(packageName: String) = toggle("paused", packageName)

    private fun packages(key: String) = settings.getStringSet(key, emptySet()).orEmpty()

    private fun toggle(key: String, packageName: String) {
        val next = packages(key).toMutableSet()
        if (!next.add(packageName)) next.remove(packageName)
        settings.edit().putStringSet(key, next).apply()
    }

    fun backup() = JSONObject().apply {
        put("profile", profile)
        put("largeText", largeText)
        put("highContrast", highContrast)
        put("colors", colors)
        put("locale", locale)
        put("notifications", notifications)
        put("adaptCode", adaptCode)
        put("favorites", JSONArray(packages("favorites")))
        put("paused", JSONArray(packages("paused")))
    }

    fun restore(data: JSONObject) {
        val edit = settings.edit()
            .putString("profile", data.optString("profile").take(60))
            .putBoolean("largeText", data.optBoolean("largeText"))
            .putBoolean("highContrast", data.optBoolean("highContrast"))
            .putString("colors", data.optString("colors", accents.first()))
            .putString("locale", data.optString("locale", "Español (Perú)"))
            .putBoolean("notifications", data.optBoolean("notifications", true))
            .putBoolean("adaptCode", data.optBoolean("adaptCode", true))
        for (key in listOf("favorites", "paused")) {
            val values = data.optJSONArray(key) ?: continue
            edit.putStringSet(key, (0 until values.length()).mapNotNull { values.optString(it).takeIf(String::isNotEmpty) }.toSet())
        }
        edit.apply()
    }
}

class DashboardBackup(
    private val context: Context,
    private val library: CloneLibrary,
    private val preferences: DashboardPreferences
) {
    fun save(uri: Uri) {
        val items = library.list()
        val manifest = JSONObject().put("version", 1).put("settings", preferences.backup())
        manifest.put("apks", JSONArray(items.map { item ->
            JSONObject().put("id", item.id).put("label", item.label).put("package", item.packageName)
                .put("size", item.size).put("imported", item.imported).put("source", item.originalPackage)
        }))
        val output = context.contentResolver.openOutputStream(uri) ?: error("No se pudo abrir el archivo de destino")
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            zip.write(manifest.toString().toByteArray())
            zip.closeEntry()
            items.forEach { item ->
                zip.putNextEntry(ZipEntry("${item.id}.apk"))
                library.file(item).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun restore(uri: Uri): Int {
        val directory = File(context.cacheDir, "restore_" + java.util.UUID.randomUUID())
        check(directory.mkdir()) { "No se pudo preparar la restauración" }
        val added = mutableListOf<SavedApk>()
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("No se pudo abrir la copia")
            ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.name == "backup.json") { "Selecciona una copia creada por Matiz" }
                val manifestFile = File(directory, "backup.json")
                manifestFile.outputStream().use { copyBounded(zip, it, 2L * 1024 * 1024) }
                val manifest = JSONObject(manifestFile.readText())
                require(manifest.getInt("version") == 1) { "La versión de la copia no es compatible" }
                val settings = manifest.getJSONObject("settings")
                val entries = manifest.getJSONArray("apks")
                require(entries.length() <= 1024) { "La copia contiene demasiados archivos" }
                val expected = (0 until entries.length()).map { entries.getJSONObject(it) }
                val ids = expected.map { it.getString("id") }
                require(ids.distinct().size == ids.size && ids.all { it.matches(Regex("[a-f0-9-]{36}")) }) { "El índice de la copia es inválido" }
                var available = directory.usableSpace / 2
                val restored = expected.mapIndexed { index, data ->
                    val name = "${ids[index]}.apk"
                    val size = data.getLong("size")
                    require(size in 1..available && zip.nextEntry?.name == name) { "La copia está incompleta o falta espacio" }
                    available -= size
                    val file = File(directory, name)
                    file.outputStream().use { check(copyBounded(zip, it, size) == size) { "El APK de la copia está incompleto" } }
                    val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
                    require(info != null && info.packageName == data.getString("package")) { "La copia contiene un APK inválido" }
                    data to file
                }
                require(zip.nextEntry == null) { "La copia contiene archivos inesperados" }
                val existing = library.list().groupBy { it.packageName to it.size }.toMutableMap()
                restored.forEach { (data, file) ->
                    val packageName = data.getString("package")
                    val key = packageName to file.length()
                    val candidates = existing[key].orEmpty()
                    if (candidates.none { sameContent(file, library.file(it)) }) {
                        val saved = library.add(file, data.getString("label"), packageName,
                            data.optBoolean("imported"), data.optString("source"))
                        added += saved
                        existing[key] = candidates + saved
                    }
                }
                preferences.restore(settings)
            }
            return added.size
        } catch (e: Exception) {
            added.forEach { runCatching { library.remove(it) } }
            throw e
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun sameContent(first: File, second: File): Boolean {
        var remaining = first.length()
        if (!second.isFile || second.length() != remaining) return false
        val firstBytes = ByteArray(32 * 1024)
        val secondBytes = ByteArray(firstBytes.size)
        DataInputStream(first.inputStream()).use { left ->
            DataInputStream(second.inputStream()).use { right ->
                while (remaining > 0) {
                    val count = minOf(remaining, firstBytes.size.toLong()).toInt()
                    left.readFully(firstBytes, 0, count)
                    right.readFully(secondBytes, 0, count)
                    if ((0 until count).any { firstBytes[it] != secondBytes[it] }) return false
                    remaining -= count
                }
            }
        }
        return true
    }

    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(32 * 1024)
        var bytes = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return bytes
            bytes += count
            require(bytes <= limit) { "Un archivo de la copia supera el tamaño indicado" }
            output.write(buffer, 0, count)
        }
    }
}
