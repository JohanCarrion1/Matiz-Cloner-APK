package com.apkcloner.app

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloneServiceDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun foregroundServiceCreatesFourIndependentClonesInSequence() {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val source = File.createTempFile("multi-clone-", ".apk", context.cacheDir)
        val library = CloneLibrary(context)
        val copies = mutableListOf<SavedApk>()
        try {
            testContext.assets.open("compat-fixture.apk").use { input -> source.outputStream().use { input.copyTo(it) } }
            val info = context.packageManager.getPackageArchiveInfo(source.path, 0)!!
            val entry = AppEntry("Fixture", info.packageName, info.versionName.orEmpty(), true, null,
                source.path, null, size = source.length())
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                repeat(4) { index ->
                    val suffix = CloneManager.uniqueSuffix(context, entry.packageName, library.list().map { it.packageName }.toSet())
                    val expected = entry.packageName + suffix
                    CloneService.acknowledge()
                    activity.onActivity { CloneService.start(it, entry, suffix, "Copia de prueba ${index + 1}", adaptCode = false) }
                    val deadline = android.os.SystemClock.elapsedRealtime() + 75_000
                    var operation = CloneService.state.value
                    while ((operation.busy || operation.completed?.packageName != expected) &&
                        operation.error == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                        android.os.SystemClock.sleep(100)
                        operation = CloneService.state.value
                        // The screen can acknowledge a successful operation before the test reads it.
                        if (!operation.busy && library.list().any { it.packageName == expected }) break
                    }
                    assertNull(operation.error)
                    assertFalse("La copia $expected seguía en la etapa ${operation.stage}", operation.busy)
                    val saved = library.list().first { it.packageName == expected }
                    copies += saved
                    assertEquals(entry.packageName, saved.originalPackage)
                    assertEquals(expected, context.packageManager.getPackageArchiveInfo(library.file(saved).path, 0)?.packageName)
                }
            }
            assertEquals(4, copies.map { it.packageName }.toSet().size)
        } finally {
            copies.forEach { item ->
                if (item.exportUri.startsWith("content:")) context.contentResolver.delete(Uri.parse(item.exportUri), null, null)
                library.remove(item)
            }
            source.delete()
            CloneService.acknowledge()
        }
    }
}
