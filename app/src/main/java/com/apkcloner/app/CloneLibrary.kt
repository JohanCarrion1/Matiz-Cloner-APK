package com.apkcloner.app

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/** Durable private APKs plus an atomic index. Cache cleanup never removes a saved clone. */
class CloneLibrary(private val context: Context) {
    private val directory = File(context.filesDir, "clones").apply { mkdirs() }
    private val index = AtomicFile(File(directory, "library.json"))

    fun list(): List<SavedApk> = synchronized(lock) { readIndex() }

    private fun readIndex(): List<SavedApk> {
        val input = try {
            index.openRead()
        } catch (e: FileNotFoundException) {
            // Some Android versions leave only the backup after an interrupted write.
            if (!index.baseFile.exists() && !File(directory, "library.json.bak").exists()) return emptyList()
            throw e
        }
        val array = JSONArray(input.bufferedReader().use { it.readText() })
        return (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            SavedApk(item.getString("id"), item.getString("label"), item.getString("packageName"),
                item.getLong("createdAt"), item.getLong("size"), item.optString("exportUri"),
                item.optBoolean("imported"), item.optString("originalPackage"))
        }.sortedByDescending { it.createdAt }
    }

    fun file(item: SavedApk): File {
        require(item.id.matches(Regex("[a-f0-9-]{36}")))
        return File(directory, "${item.id}.apk")
    }

    fun add(source: File, label: String, packageName: String, imported: Boolean = false, originalPackage: String = ""): SavedApk {
        val item = SavedApk(UUID.randomUUID().toString(), label, packageName,
            System.currentTimeMillis(), source.length(), imported = imported, originalPackage = originalPackage)
        val dest = file(item)
        try {
            source.copyTo(dest)
            check(dest.length() > 0) { "El APK está vacío" }
            synchronized(lock) { write(readIndex() + item) }
            return item
        } catch (e: Exception) { dest.delete(); throw e }
    }

    fun exported(item: SavedApk, uri: String) {
        synchronized(lock) {
            write(readIndex().map { if (it.id == item.id) it.copy(exportUri = uri) else it })
        }
    }

    fun remove(item: SavedApk) = removeAll(listOf(item))

    fun removeAll(items: List<SavedApk>) {
        val ids = items.map { it.id }.toSet()
        synchronized(lock) {
            write(readIndex().filterNot { it.id in ids })
            items.forEach { file(it).delete() }
        }
    }

    fun rename(item: SavedApk, label: String) {
        synchronized(lock) {
            write(readIndex().map { if (it.id == item.id) it.copy(label = label) else it })
        }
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
            put("originalPackage", item.originalPackage)
        }) }
        val out = index.startWrite()
        try { out.write(array.toString().toByteArray()); index.finishWrite(out) }
        catch (e: Exception) { index.failWrite(out); throw e }
    }

    private companion object {
        // The activity's view model and CloneService use separate instances in the same process.
        val lock = Any()
    }
}

data class SavedApk(val id: String, val label: String, val packageName: String,
                    val createdAt: Long, val size: Long, val exportUri: String = "",
                    val imported: Boolean = false, val originalPackage: String = "")
