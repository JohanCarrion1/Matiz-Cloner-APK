package com.apkcloner.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.core.CloneException
import com.apkcloner.app.core.CloneSigner
import java.io.File

object CloneManager {

    private const val KEYSTORE_ASSET = "cloner.keystore"
    private const val KEYSTORE_PASS = "cloner123"
    private const val KEY_ALIAS = "cloner"
    const val OUTPUT_DIR = "APKCloner"

    fun uniqueSuffix(context: Context, originalPackage: String, base: String = ".clone"): String {
        val pm = context.packageManager
        var candidate = base
        var counter = 1
        while (isInstalled(pm, originalPackage + candidate)) {
            counter++
            candidate = ".clone$counter"
        }
        return candidate
    }

    private fun isInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            pm.getPackageInfo(packageName, 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun runClone(
        context: Context,
        entry: AppEntry,
        suffix: String,
        progress: (String) -> Unit
    ): ClonePipeline.Result {
        val keystore = context.assets.open(KEYSTORE_ASSET).use { it.readBytes() }
        val signer = CloneSigner(
            keystore,
            KEYSTORE_PASS.toCharArray(),
            KEY_ALIAS,
            KEYSTORE_PASS.toCharArray()
        )
        val workDir = File(context.cacheDir, "clone_work")
        workDir.mkdirs()
        val pipeline = ClonePipeline(workDir, signer)

        val sources = ArrayList<File>()
        sources.add(File(entry.sourceDir))
        entry.splitDirs?.forEach { sources.add(File(it)) }

        return pipeline.clone(
            sourceApks = sources,
            originalPackage = entry.packageName,
            suffix = suffix,
            originalLabel = entry.appName,
            progress = progress
        )
    }

    fun saveToDownloads(context: Context, fileName: String, src: File): String {
        val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$OUTPUT_DIR"
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            resolver.delete(
                downloads,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(fileName, "$relPath%")
            )
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(downloads, values)
                ?: throw CloneException("No se pudo crear el archivo en Descargas")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                } ?: throw CloneException("No se pudo escribir en Descargas")
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                OUTPUT_DIR
            )
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw CloneException("No se pudo crear el directorio de destino")
            }
            src.copyTo(File(dir, fileName), overwrite = true)
        }
        return "Download/$OUTPUT_DIR/$fileName"
    }

    fun cloneFileName(appName: String): String {
        val safe = appName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
            .ifBlank { "app" }
        return "${safe}_clon.apk"
    }
}
