package com.apkcloner.app

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpgradeDataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun writeMarker() {
        val item = CloneLibrary(context).import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        val prefs = context.getSharedPreferences("upgrade-proof", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putString("sentinel", "retained").putString("item", item.id)
            .putLong("firstInstall", context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime).commit())
    }
    @Test fun assertMarkerAfterUpdate() {
        val prefs = context.getSharedPreferences("upgrade-proof", Context.MODE_PRIVATE)
        assertEquals("retained", prefs.getString("sentinel", null))
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(prefs.getLong("firstInstall", -1), info.firstInstallTime)
        assertEquals(InstrumentationRegistry.getArguments().getString("expectedVersion"), info.versionName)
        val library = CloneLibrary(context)
        val item = library.list().first { it.id == prefs.getString("item", null) }
        assertTrue(library.file(item).length() > 0)
        assertNotNull(context.packageManager.getPackageArchiveInfo(library.file(item).path, 0))
        library.remove(item)
        assertTrue(prefs.edit().clear().commit())
    }
}
