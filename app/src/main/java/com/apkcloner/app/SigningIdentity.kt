package com.apkcloner.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.security.MessageDigest

object SigningIdentity {
    @Suppress("DEPRECATION")
    fun fingerprints(info: PackageInfo): Set<String> = info.signatures.orEmpty().map {
        MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { byte -> "%02x".format(byte) }
    }.toSet()

    @Suppress("DEPRECATION")
    fun describe(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        val fingerprints = fingerprints(info)
        val status = if (fingerprints == setOf(BuildConfig.SIGNING_SHA256)) "Firma permanente verificada" else "Firma distinta a la identidad de actualizaciones"
        return "$status\nSHA-256: ${fingerprints.joinToString()}\nCódigo de versión: ${info.longVersionCodeCompat()}"
    }

    @Suppress("DEPRECATION")
    fun PackageInfo.longVersionCodeCompat(): Long = if (android.os.Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
}
