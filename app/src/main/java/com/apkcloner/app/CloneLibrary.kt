package com.apkcloner.app

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Durable private APKs plus an atomic index. Cache cleanup never removes a saved clone. */
class CloneLibrary(private val context: Context) {
    private val directory = File(context.filesDir, "clones").apply { mkdirs() }
    private val index = AtomicFile(File(directory, "library.json"))

    @Synchronized fun list(): List<SavedApk> {
        if (!index.baseFile.exists()) return emptyList()
        val array = JSONArray(index.openRead().bufferedReader().use { it.readText() })
        return (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            SavedApk(item.getString("id"), item.getString("label"), item.getString("packageName"),
                item.getLong("createdAt"), item.getLong("size"), item.optString("exportUri"),
                item.optBoolean("imported"))
        }.sortedByDescending { it.createdAt }
    }

    fun file(item: SavedApk): File {
        require(item.id.matches(Regex("[a-f0-9-]{36}")))
        return File(directory, "${item.id}.apk")
    }

    @Synchronized fun add(source: File, label: String, packageName: String, imported: Boolean = false): SavedApk {
        val item = SavedApk(UUID.randomUUID().toString(), label, packageName,
            System.currentTimeMillis(), source.length(), imported = imported)
        val dest = file(item)
        try {
            source.copyTo(dest)
            check(dest.length() > 0) { "El APK está vacío" }
            write(list() + item)
            return item
        } catch (e: Exception) { dest.delete(); throw e }
    }

    @Synchronized fun exported(item: SavedApk, uri: String) {
        write(list().map { if (it.id == item.id) it.copy(exportUri = uri) else it })
    }

    @Synchronized fun remove(item: SavedApk) {
        write(list().filterNot { it.id == item.id })
        file(item).delete()
    }

    fun import(uri: Uri): SavedApk {
        val temp = File.createTempFile("import_", ".apk", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                ?: error("No se pudo abrir el archivo seleccionado")
            val info = context.packageManager.getPackageArchiveInfo(temp.path, 0)
                ?: error("Selecciona un APK completo y válido; los archivos XAPK/APKS no son compatibles")
            val app = info.applicationInfo.apply { sourceDir = temp.path; publicSourceDir = temp.path }
            val label = context.packageManager.getApplicationLabel(app).toString()
            return add(temp, label, info.packageName, imported = true)
        } finally { temp.delete() }
    }

    private fun write(items: List<SavedApk>) {
        val array = JSONArray()
        items.forEach { item -> array.put(JSONObject().apply {
            put("id", item.id); put("label", item.label); put("packageName", item.packageName)
            put("createdAt", item.createdAt); put("size", item.size)
            put("exportUri", item.exportUri); put("imported", item.imported)
        }) }
        val out = index.startWrite()
        try { out.write(array.toString().toByteArray()); index.finishWrite(out) }
        catch (e: Exception) { index.failWrite(out); throw e }
    }
}

data class SavedApk(val id: String, val label: String, val packageName: String,
                    val createdAt: Long, val size: Long, val exportUri: String = "",
                    val imported: Boolean = false)
