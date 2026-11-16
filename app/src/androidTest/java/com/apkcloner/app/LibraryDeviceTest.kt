package com.apkcloner.app

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LibraryDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val created = mutableListOf<SavedApk>()
    private var exportUri: Uri? = null

    @After fun cleanup() {
        created.forEach { CloneLibrary(context).remove(it) }
        exportUri?.let { context.contentResolver.delete(it, null, null) }
    }

    @Test fun importedApkSurvivesCacheCleanupAndRepositoryRecreation() {
        val item = CloneLibrary(context).import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        created.add(item)
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        val reopened = CloneLibrary(context)
        assertTrue(reopened.list().any { it.id == item.id && it.packageName == context.packageName })
        assertTrue(reopened.file(item).length() > 0)
        assertNotNull(context.packageManager.getPackageArchiveInfo(reopened.file(item).path, 0))
    }

    @Test fun exportIsIndependentOfPrivateLibraryAndNeedsNoStoragePermission() {
        val repository = CloneLibrary(context)
        val item = repository.import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        created.add(item)
        val uri = Uri.parse(CloneManager.saveToDownloads(context,
            CloneManager.cloneFileName("Mi clon", item.id), repository.file(item)))
        exportUri = uri
        repository.exported(item, uri.toString())
        assertEquals(uri.toString(), CloneLibrary(context).list().first { it.id == item.id }.exportUri)
        repository.remove(item)
        assertFalse(repository.file(item).exists())
        context.contentResolver.openInputStream(uri).use { assertTrue(it!!.read() >= 0) }
    }

    @Test fun failedCopyDoesNotAddBrokenLibraryEntry() {
        val repository = CloneLibrary(context)
        val before = repository.list()
        try {
            repository.add(File(context.cacheDir, "does-not-exist.apk"), "Missing", "test.missing")
            fail("Copy should fail")
        } catch (_: java.io.FileNotFoundException) { }
        assertEquals(before, repository.list())
    }

    @Test fun libraryScreenAndSelectionSurviveActivityRecreation() {
        val item = CloneLibrary(context).import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        created.add(item)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            assertTrue(device.wait(Until.hasObject(By.text("Aplicaciones")), 10000))
            device.findObject(By.text("Mis APK")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
            activity.recreate()
            assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
            assertTrue(device.wait(Until.hasObject(By.text("Reinstalar")), 10000))
        }
    }
}
