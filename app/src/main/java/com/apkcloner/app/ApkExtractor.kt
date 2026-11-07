package com.apkcloner.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

object ApkExtractor {

    data class Result(val success: Boolean, val message: String)

    const val OUTPUT_DIR = "APKCloner"

    fun extract(context: Context, entry: AppEntry): Result {
        return try {
            val safeName = entry.appName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
                .ifBlank { "app" }
            val dirName = "${safeName}_${entry.packageName}"
            val files = buildList {
                add(File(entry.sourceDir))
                entry.splitDirs?.forEach { add(File(it)) }
            }
            val unreadable = files.filterNot { it.exists() && it.canRead() }
            if (unreadable.isNotEmpty()) {
                return Result(false, "Sin permiso para leer APK: ${unreadable.first().absolutePath}. " +
                    "En Android 10+, necesitas permisos especiales para leer APKs de otras apps.")
            }
            if (Build.VERSION.SDK_INT >= 29) {
                extractWithMediaStore(context, dirName, files)
            } else {
                extractLegacy(dirName, files)
            }
        } catch (e: Exception) {
            Result(false, "Error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun extractWithMediaStore(
        context: Context,
        dirName: String,
        files: List<File>
    ): Result {
        val resolver = context.contentResolver
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$OUTPUT_DIR/$dirName"

        for (src in files) {
            if (!src.exists() || !src.canRead()) {
                return Result(false, "No se puede leer el archivo: ${src.absolutePath}")
            }

            resolver.delete(
                downloads,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(src.name, "$relPath%")
            )

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(downloads, values)
                ?: return Result(false, "No se pudo crear el archivo ${src.name} en MediaStore")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { input ->
                        input.copyTo(out)
                        out.flush()
                    }
                } ?: return Result(false, "No se pudo abrir el flujo de escritura para ${src.name}")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                val rowsUpdated = resolver.update(uri, values, null, null)
                if (rowsUpdated <= 0) {
                    resolver.delete(uri, null, null)
                    return Result(false, "No se pudo finalizar la escritura de ${src.name}")
                }
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                return Result(false, "Error al copiar ${src.name}: ${e.message}")
            }
        }

        return Result(true, "OK: ${files.size} APK en Download/$OUTPUT_DIR/$dirName")
    }

    private fun extractLegacy(dirName: String, files: List<File>): Result {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "$OUTPUT_DIR/$dirName"
        )
        if (!dir.isDirectory && !dir.mkdirs()) {
            return Result(false, "No se pudo crear el directorio de destino")
        }
        for (src in files) {
            src.copyTo(File(dir, src.name), overwrite = true)
        }
        return Result(true, "OK: ${files.size} APK en Download/$OUTPUT_DIR/$dirName")
    }

    fun extractMultiple(
        context: Context,
        entries: List<AppEntry>,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean
    ): Pair<Int, Int> {
        var ok = 0
        var fail = 0
        for ((index, entry) in entries.withIndex()) {
            if (isCancelled()) break
            onProgress("(${index + 1}/${entries.size}) ${entry.appName}")
            val result = extract(context, entry)
            if (result.success) ok++ else fail++
        }
        return ok to fail
    }
}
