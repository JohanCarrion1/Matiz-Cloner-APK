package com.apkcloner.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.apkcloner.app.SigningIdentity.longVersionCodeCompat
import java.io.File
import java.util.zip.ZipFile

object ApkInspector {
    fun nativeAbis(file: File): Set<String> = ZipFile(file).use { zip ->
        zip.entries().asSequence().filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }
            .map { it.name.split('/')[1] }.toSet()
    }

    @Suppress("DEPRECATION")
    fun report(context: Context, file: File): String {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES or PackageManager.GET_PROVIDERS)
            ?: error("Android no puede leer el APK")
        val abi = nativeAbis(file)
        val signature = SigningIdentity.fingerprints(info)
        val installed = runCatching { pm.getPackageInfo(info.packageName, PackageManager.GET_SIGNATURES) }.getOrNull()
        val update = when {
            installed == null -> "Instalación independiente"
            signature != SigningIdentity.fingerprints(installed) -> "No puede actualizar la instalación existente: firma diferente"
            info.longVersionCodeCompat() < installed.longVersionCodeCompat() -> "La firma coincide, pero el APK tiene una versión inferior"
            else -> "Firma compatible con la instalación existente"
        }
        val conflicts = info.providers.orEmpty().flatMap { it.authority.orEmpty().split(';') }.mapNotNull { authority ->
            pm.resolveContentProvider(authority, 0)?.packageName?.takeIf { it != info.packageName }?.let { "$authority → $it" }
        }
        val dexCount = ZipFile(file).use { zip -> zip.entries().asSequence().count { it.name.matches(Regex("classes[0-9]*\\.dex")) } }
        return buildString {
            append("Paquete: ${info.packageName}\nVersión: ${info.versionName} (${info.longVersionCodeCompat()})\n")
            append("Android mínimo: API ${info.applicationInfo.minSdkVersion}\nTeléfono: API ${Build.VERSION.SDK_INT}\n\n")
            append("Arquitecturas del APK: ${abi.ifEmpty { setOf("Sin bibliotecas nativas") }.joinToString()}\n")
            append("Arquitecturas del teléfono: ${Build.SUPPORTED_ABIS.joinToString()}\n")
            if (abi.isNotEmpty() && abi.none { it in Build.SUPPORTED_ABIS }) append("Incompatible: no hay una arquitectura nativa compatible.\n")
            append("Archivos de código: $dexCount\n\n$update\nSHA-256 del certificado: ${signature.joinToString()}\n")
            if (conflicts.isNotEmpty()) append("\nProveedores en conflicto:\n${conflicts.joinToString("\n")}\nRecrea el clon con esta versión.")
        }
    }
}
