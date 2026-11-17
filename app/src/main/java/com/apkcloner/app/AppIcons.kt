package com.apkcloner.app

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Load only visible app icons and bound retention; don't decode every installed app at startup. */
object AppIcons {
    private val cache = LruCache<String, Drawable.ConstantState>(16)
    suspend fun load(context: Context, packageName: String): Drawable? = withContext(Dispatchers.IO) {
        cache.get(packageName)?.newDrawable(context.resources) ?: runCatching {
            context.packageManager.getApplicationIcon(packageName).also { icon ->
                icon.constantState?.let { cache.put(packageName, it) }
            }
        }.getOrNull()
    }
    suspend fun archive(context: Context, file: java.io.File): Drawable? = withContext(Dispatchers.IO) {
        val key = "apk:${file.absolutePath}:${file.length()}:${file.lastModified()}"
        cache.get(key)?.newDrawable(context.resources) ?: runCatching {
            val info = context.packageManager.getPackageArchiveInfo(file.path, 0)?.applicationInfo
                ?: return@runCatching null
            info.sourceDir = file.path
            info.publicSourceDir = file.path
            context.packageManager.getApplicationIcon(info).also { icon ->
                icon.constantState?.let { cache.put(key, it) }
            }
        }.getOrNull()
    }

}
