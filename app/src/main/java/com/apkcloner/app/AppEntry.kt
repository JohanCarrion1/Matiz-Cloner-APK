package com.apkcloner.app

import android.graphics.drawable.Drawable

data class AppEntry(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val isUserApp: Boolean,
    val icon: Drawable?,
    val sourceDir: String,
    val splitDirs: Array<String>?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AppEntry) return false
        return packageName == other.packageName
    }

    override fun hashCode(): Int = packageName.hashCode()
}
