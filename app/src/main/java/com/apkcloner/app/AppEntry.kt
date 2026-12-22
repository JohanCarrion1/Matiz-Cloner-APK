package com.apkcloner.app

import android.graphics.drawable.Drawable

data class AppEntry(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val isUserApp: Boolean,
    val icon: Drawable?,
    val sourceDir: String,
    val splitDirs: Array<String>?,
    val versionCode: Long = 0L,
    val lastUpdated: Long = 0L,
    val size: Long = 0L
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AppEntry) return false
        return packageName == other.packageName && appName == other.appName &&
            versionName == other.versionName && isUserApp == other.isUserApp &&
            sourceDir == other.sourceDir && splitDirs.contentEquals(other.splitDirs) &&
            versionCode == other.versionCode && lastUpdated == other.lastUpdated && size == other.size
    }

    override fun hashCode(): Int = packageName.hashCode()
}
