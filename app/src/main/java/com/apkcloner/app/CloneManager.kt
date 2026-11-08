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
import com.apkcloner.app.core.KeystoreHelper
import java.io.File
import java.io.FileOutputStream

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
            val sourceFile = tryGetApkFile(context, entry.packageName, entry.sourceDir, workDir)
            if (sourceFile != null) {
                sources.add(sourceFile)
                progress("✓ APK principal encontrado: ${sourceFile.name}")
            } else {
                throw CloneException(
                    "No se puede leer el APK de ${entry.appName}.\n\n" +
                    "En Android 10 o superior, el sistema no permite leer APKs de otras apps.\n\n" +
                    "Soluciones:\n" +
                    "1. Usa Android 9 o inferior\n" +
                    "2. Ten root en tu dispositivo\n" +
                    "3. Copia manualmente el APK a la carpeta Descargas\n" +
                    "4. Usa una app como 'APK Extractor' para extraer el APK primero"
                )
            }
            
            entry.splitDirs?.forEach { splitDir ->
                val splitFile = tryGetApkFile(context, entry.packageName, splitDir, workDir)
                if (splitFile != null) {
                    sources.add(splitFile)
                    progress("Split APK encontrado: ${splitFile.name}")
                } else {
                    progress("Advertencia: No se puede leer el split APK: $splitDir")
                }
            }
            
            if (sources.isEmpty()) {
                throw CloneException("No se pudo leer ningún APK de ${entry.appName}. " +
                    "Verifica que la app esté instalada y que tengas permisos para leer sus APKs.")
            }
        } catch (e: SecurityException) {
            throw CloneException("Permiso denegado al intentar leer el APK: ${e.message}. " +
                "En Android 10+, necesitas permisos especiales para leer APKs de otras apps.")
        } catch (e: Exception) {
            throw CloneException("Error al obtener el APK: ${e.message}")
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

    /**
     * Attempts to get the APK file for a given package, trying multiple methods.
     * Works on different Android versions.
     * 
     * Note: On Android 10+, reading other apps' APKs is restricted by the system.
     * This method tries all available workarounds.
     */
    private fun tryGetApkFile(context: Context, packageName: String, defaultPath: String, workDir: File): File? {
        return try {
            // Method 1: Try direct file access (works on Android 9 and below)
            val directFile = File(defaultPath)
            if (directFile.exists() && directFile.canRead()) {
                return directFile
            }
            
            // Method 2: Try via PackageManager with different flags
            val pm = context.packageManager
            val flagCombinations = listOf(
                0,
                PackageManager.MATCH_ALL,
                PackageManager.GET_META_DATA,
                PackageManager.MATCH_ALL or PackageManager.GET_META_DATA,
                PackageManager.MATCH_UNINSTALLED_PACKAGES,
                PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES
            )
            
            for (flags in flagCombinations) {
                try {
                    val appInfo = pm.getApplicationInfo(packageName, flags)
                    val sourceFile = File(appInfo.sourceDir)
                    if (sourceFile.exists() && sourceFile.canRead()) {
                        return sourceFile
                    }
                } catch (e: Exception) {
                    // Try next flag combination
                    continue
                }
                
                try {
                    val packageInfo = pm.getPackageInfo(packageName, flags)
                    val sourceFile = File(packageInfo.applicationInfo.sourceDir)
                    if (sourceFile.exists() && sourceFile.canRead()) {
                        return sourceFile
                    }
                } catch (e: Exception) {
                    // Try next flag combination
                    continue
                }
            }
            
            // Method 3: For Android 10+, try to copy via PackageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val pm = context.packageManager
                    val packageInfo = pm.getPackageInfo(packageName, PackageManager.MATCH_ALL)
                    val apkPath = packageInfo.applicationInfo.sourceDir
                    val cachedApk = File(workDir, "${packageName}_${System.currentTimeMillis()}.apk")
                    
                    // Try to copy the file to our cache directory
                    try {
                        File(apkPath).copyTo(cachedApk, overwrite = true)
                        if (cachedApk.exists() && cachedApk.length() > 0L) {
                            return cachedApk
                        }
                    } catch (e: Exception) {
                        // Try using URI
                        try {
                            val apkUri = android.net.Uri.parse(apkPath)
                            context.contentResolver.openInputStream(apkUri)?.use { input ->
                                FileOutputStream(cachedApk).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (cachedApk.exists() && cachedApk.length() > 0L) {
                                return cachedApk
                            }
                        } catch (e2: Exception) {
                            // Try using file:// URI
                            try {
                                val fileUri = android.net.Uri.fromFile(File(apkPath))
                                context.contentResolver.openInputStream(fileUri)?.use { input ->
                                    FileOutputStream(cachedApk).use { output ->
                                        input.copyTo(output)
                                    }
                                }
                                if (cachedApk.exists() && cachedApk.length() > 0L) {
                                    return cachedApk
                                }
                            } catch (e3: Exception) {
                                // Ignore
                            }
                        }
                    }
                    
                    // Try using PackageManager.getPackageArchiveInfo
                    try {
                        val apkFile = File(apkPath)
                        if (apkFile.exists()) {
                            val archiveInfo = pm.getPackageArchiveInfo(apkPath, 0)
                            if (archiveInfo != null) {
                                // If we can get archive info, try to copy the file
                                apkFile.copyTo(cachedApk, overwrite = true)
                                if (cachedApk.exists() && cachedApk.length() > 0L) {
                                    return cachedApk
                                }
                            }
                        }
                    } catch (e2: Exception) {
                        // Ignore
                    }
                } catch (e: Exception) {
                    // Ignore
                }
            }
            
            // Method 4: Try using public directory
            try {
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val possiblePaths = listOf(
                    "$publicDir/$packageName.apk",
                    "$publicDir/${packageName.replace(".", "_")}.apk"
                )
                for (path in possiblePaths) {
                    val file = File(path)
                    if (file.exists() && file.canRead()) {
                        return file
                    }
                }
            } catch (e: Exception) {
                // Ignore
            }
            
            // Method 5: Try app's private directory (requires root)
            try {
                val appDir = File("/data/app/")
                if (appDir.exists() && appDir.canRead()) {
                    val baseFiles = appDir.listFiles() ?: arrayOf()
                    for (dir in baseFiles) {
                        if (dir.name.startsWith("$packageName-") || dir.name == packageName) {
                            val apkFile = File(dir, "base.apk")
                            if (apkFile.exists() && apkFile.canRead()) {
                                // Copy to our work directory since /data is not accessible
                                val cachedApk = File(workDir, "${packageName}_base.apk")
                                apkFile.copyTo(cachedApk, overwrite = true)
                                if (cachedApk.exists() && cachedApk.length() > 0L) {
                                    return cachedApk
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Ignore - /data is not accessible without root
            }
            
            // Method 6: Try common APK extractor directories
            try {
                val extractorDirs = listOf(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    File(Environment.getExternalStorageDirectory(), "APK"),
                    File(Environment.getExternalStorageDirectory(), "apk"),
                    File(Environment.getExternalStorageDirectory(), "APK_Extractor")
                )
                for (dir in extractorDirs) {
                    if (dir.exists()) {
                        val files = dir.listFiles() ?: continue
                        for (file in files) {
                            if (file.name.contains(packageName, ignoreCase = true) && 
                                file.name.endsWith(".apk")) {
                                return file
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Ignore
            }
            
            null
        } catch (e: Exception) {
            null
        }
    }

    fun cloneFileName(appName: String): String {
        val safe = appName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
            .ifBlank { "app" }
        return "${safe}_clon.apk"
    }
}
