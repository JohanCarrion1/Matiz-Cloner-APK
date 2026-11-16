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
}
