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
        val keystore = try {
            context.assets.open(KEYSTORE_ASSET).use { it.readBytes() }
        } catch (e: Exception) {
            progress("Generando keystore temporal...")
            KeystoreHelper.createKeystore()
        }
        
        val keystorePass = try {
            KEYSTORE_PASS
        } catch (e: Exception) {
            KeystoreHelper.getKeystorePassword()
        }
        
        val keyAlias = try {
            KEY_ALIAS
        } catch (e: Exception) {
            KeystoreHelper.getKeyAlias()
        }
        
        val keyPass = try {
            KEYSTORE_PASS
        } catch (e: Exception) {
            KeystoreHelper.getKeyPassword()
        }
        
        val signer = try {
            CloneSigner(
                keystore,
                keystorePass.toCharArray(),
                keyAlias,
                keyPass.toCharArray()
            )
        } catch (e: CloneException) {
            throw e
        } catch (e: Exception) {
            throw CloneException("Error al cargar el keystore: ${e.message}. Intentando generar uno nuevo...")
        }
        
        val workDir = File(context.cacheDir, "clone_work")
        if (!workDir.exists() && !workDir.mkdirs()) {
            throw CloneException("No se pudo crear el directorio de trabajo: ${workDir.absolutePath}")
        }
        val pipeline = ClonePipeline(workDir, signer)

        val sources = ArrayList<File>()
        
        try {
            val sourceFile = File(entry.sourceDir)
            if (sourceFile.exists() && sourceFile.canRead()) {
                sources.add(sourceFile)
            } else {
                throw CloneException("No se puede leer el APK principal: ${entry.sourceDir}. " +
                    "En Android 10+, necesitas permisos especiales para leer APKs de otras apps.")
            }
            
            entry.splitDirs?.forEach { splitDir ->
                val splitFile = File(splitDir)
                if (splitFile.exists() && splitFile.canRead()) {
                    sources.add(splitFile)
                } else {
                    progress("Advertencia: No se puede leer el split APK: $splitDir")
                }
            }
            
            if (sources.isEmpty()) {
                throw CloneException("No se pudo leer ningún APK de la app ${entry.appName}. " +
                    "Verifica que la app esté instalada y que tengas permisos para leer su APK.")
            }
        } catch (e: SecurityException) {
            throw CloneException("Permiso denegado al intentar leer el APK: ${e.message}. " +
                "En Android 10+, necesitas el permiso READ_EXTERNAL_STORAGE y la app debe estar en almacenamiento externo.")
        }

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
                ?: throw CloneException("No se pudo crear el archivo en Descargas. Verifica los permisos.")
            
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { input ->
                        input.copyTo(out)
                        out.flush()
                    }
                } ?: throw CloneException("No se pudo abrir el flujo de escritura en Descargas")
                
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                val rowsUpdated = resolver.update(uri, values, null, null)
                if (rowsUpdated <= 0) {
                    throw CloneException("No se pudo finalizar la escritura del archivo")
                }
                
                return uri.toString()
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw CloneException("Error al guardar el archivo: ${e.message}", e)
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                OUTPUT_DIR
            )
            if (!dir.exists() && !dir.mkdirs()) {
                throw CloneException("No se pudo crear el directorio: ${dir.absolutePath}")
            }
            val dest = File(dir, fileName)
            src.copyTo(dest, overwrite = true)
            if (!dest.exists() || dest.length() == 0L) {
                throw CloneException("El archivo copiado está vacío o no se creó")
            }
            return dest.absolutePath
        }
    }

    fun cloneFileName(appName: String): String {
        val safe = appName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
            .ifBlank { "app" }
        return "${safe}_clon.apk"
    }
}
