package com.apkcloner.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.core.CloneException
import com.apkcloner.app.core.CloneSigner
import java.io.File
import java.util.UUID

internal fun firstAvailableCloneSuffix(originalPackage: String, reserved: Set<String>, installed: (String) -> Boolean): String {
    var number = 1
    while (true) {
        val suffix = if (number == 1) ".clone" else ".clone$number"
        val candidate = originalPackage + suffix
        if (candidate !in reserved && !installed(candidate)) return suffix
        number++
    }
}

object CloneManager {
    const val OUTPUT_DIR = "APKCloner"

    fun isInstalled(context: Context, packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        false
    }

    fun uniqueSuffix(context: Context, originalPackage: String, reserved: Set<String>): String =
        firstAvailableCloneSuffix(originalPackage, reserved) { isInstalled(context, it) }

    fun runClone(context: Context, entry: AppEntry, suffix: String, label: String,
                 adaptCode: Boolean = true, progress: (String) -> Unit): ClonePipeline.Result {
        val sources = listOf(File(entry.sourceDir)) + entry.splitDirs.orEmpty().map { File(it) }
        sources.firstOrNull { !it.isFile || !it.canRead() }?.let {
            throw CloneException("No se puede leer ${it.name}. Vuelve a cargar la lista de aplicaciones.")
        }
        val bytes = sources.sumOf { it.length() }
        check(context.filesDir.usableSpace > bytes * 5) {
            "No hay espacio suficiente para los archivos temporales y el clon. Libera al menos ${android.text.format.Formatter.formatFileSize(context, bytes * 5)} y vuelve a intentarlo."
        }
        // Never replace an unreadable split with the base APK or silently omit it.
        val signer = CloneSigner(context.assets.open("cloner.keystore").use { it.readBytes() },
            "cloner123".toCharArray(), "cloner", "cloner123".toCharArray())
        val workDir = File(context.cacheDir, "clone_${UUID.randomUUID()}").apply { mkdirs() }
        return try {
            ClonePipeline(workDir, signer).clone(sources, entry.packageName, suffix,
                entry.appName, label, adaptCode, progress)
        } catch (e: OutOfMemoryError) {
            workDir.deleteRecursively()
            throw CloneException("No hay memoria suficiente para clonar esta aplicación en este dispositivo. Prueba una app más pequeña.", e)
        } catch (e: Exception) {
            workDir.deleteRecursively()
            throw e
        }
    }

    fun saveToDownloads(context: Context, fileName: String, src: File): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$OUTPUT_DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("No se pudo crear el archivo en Descargas")
            try {
                resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                    ?: error("No se pudo escribir en Descargas")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) > 0)
                return uri.toString()
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), OUTPUT_DIR)
        check(dir.isDirectory || dir.mkdirs()) { "No se pudo abrir Descargas" }
        var dest = File(dir, fileName)
        var index = 1
        while (dest.exists()) dest = File(dir, "${fileName.removeSuffix(".apk")}_${index++}.apk")
        try { src.copyTo(dest) } catch (e: Exception) { dest.delete(); throw e }
        return dest.absolutePath
    }

    fun cloneFileName(label: String, id: String): String {
        val safe = label.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim().take(60).ifBlank { "Clon" }
        return "${safe}_${id.take(8)}.apk"
    }
}
