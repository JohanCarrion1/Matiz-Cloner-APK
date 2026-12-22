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
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class LibraryDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val created = mutableListOf<SavedApk>()
    private var exportUri: Uri? = null

    @After fun cleanup() {
        // UTP uninstalls the test app after the suite; keep diagnostics in shell-owned shared storage.
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("sh -c 'mkdir -p /sdcard/Download/apk-cloner-test; cp -R /sdcard/Android/data/${context.packageName}/files/screenshots/. /sdcard/Download/apk-cloner-test/'")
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
        } catch (_: kotlin.io.NoSuchFileException) { }
        assertEquals(before, repository.list())
    }

    @Test fun concurrentWritesFromSeparateLibraryInstancesKeepEveryEntry() {
        val source = File.createTempFile("library-test-", ".apk", context.cacheDir)
        val executor = Executors.newFixedThreadPool(2)
        val barrier = CyclicBarrier(2)
        try {
            source.writeText("test payload")
            val writes = (1..2).map { writer ->
                executor.submit {
                    val repository = CloneLibrary(context)
                    repeat(8) { index ->
                        barrier.await(10, TimeUnit.SECONDS)
                        val item = repository.add(source, "Test $writer-$index", "test.writer$writer")
                        synchronized(created) { created.add(item) }
                    }
                }
            }
            writes.forEach { it.get(30, TimeUnit.SECONDS) }
            val reopened = CloneLibrary(context)
            val savedIds = reopened.list().map { it.id }.toSet()
            assertEquals(16, created.size)
            assertTrue(savedIds.containsAll(created.map { it.id }))
            assertTrue(created.all { reopened.file(it).readText() == "test payload" })
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
            source.delete()
        }
    }

    @Test fun libraryRecoversWhenOnlyThePreviousIndexExists() {
        val repository = CloneLibrary(context)
        val item = repository.import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        created.add(item)
        val directory = repository.file(item).parentFile!!
        val index = File(directory, "library.json")
        val backup = File(directory, "library.json.bak")
        assertFalse(backup.exists())
        assertTrue(index.renameTo(backup))
        try {
            assertTrue(CloneLibrary(context).list().any { it.id == item.id })
            assertTrue(index.isFile)
        } finally {
            if (!index.exists()) backup.renameTo(index)
        }
    }

    @Test fun dashboardOpensAllFourSectionsAndSwitchesViewModes() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.text("Tus aplicaciones")), 15000))
            device.findObject(By.desc("Vista de cuadrícula")).click()
            assertTrue(device.wait(Until.hasObject(By.desc("Vista de lista")), 10000))
            device.findObject(By.text("Mis clones")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Tus aplicaciones clonadas")), 10000))
            device.findObject(By.text("Mis APK")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
            device.findObject(By.text("Ajustes")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Mi perfil")), 10000))
            device.findObject(By.text("Apariencia")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Cian neón")), 10000))
            device.pressBack()
        }
    }

    @Test fun backupRestoresTheLibraryAndLocalProfile() {
        val repository = CloneLibrary(context)
        val preferences = DashboardPreferences(context)
        val originalProfile = preferences.profile
        val archive = File.createTempFile("library-backup-", ".zip", context.cacheDir)
        val item = repository.import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        try {
            preferences.profile = "Perfil de prueba"
            val backup = DashboardBackup(context, repository, preferences)
            backup.save(Uri.fromFile(archive))
            repository.remove(item)
            preferences.profile = ""
            val before = repository.list().map { it.id }.toSet()
            assertEquals(1, backup.restore(Uri.fromFile(archive)))
            created += repository.list().filter { it.id !in before }
            assertTrue(created.any { it.packageName == item.packageName && it.size == item.size })
            assertEquals("Perfil de prueba", preferences.profile)
            assertEquals(0, backup.restore(Uri.fromFile(archive)))
        } finally {
            repository.remove(item)
            preferences.profile = originalProfile
            archive.delete()
        }
    }

    @Test fun libraryScreenAndSelectionSurviveActivityRecreation() {
        val item = CloneLibrary(context).import(Uri.fromFile(File(context.applicationInfo.sourceDir)))
        created.add(item)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            assertTrue(device.wait(Until.hasObject(By.text("Aplicaciones")), 10000))
            val screenshots = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
            device.waitForIdle()
            device.takeScreenshot(File(screenshots, "01-applications.png"))
            device.findObject(By.text("Mis APK")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
            activity.recreate()
            assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
            // The card may extend below the viewport on small screens; verify scrolling reaches its action.
            var reinstallVisible = device.wait(Until.hasObject(By.text("Reinstalar")), 1500)
            repeat(12) {
                if (!reinstallVisible) {
                    activity.onActivity { screen ->
                        screen.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler)
                            .scrollBy(0, (64 * screen.resources.displayMetrics.density).toInt())
                    }
                    reinstallVisible = device.wait(Until.hasObject(By.text("Reinstalar")), 500)
                }
            }
            assertTrue("Reinstall action must be reachable by scrolling", reinstallVisible)
            device.waitForIdle()
            device.takeScreenshot(File(screenshots, "02-library.png"))
            try {
                device.setOrientationLeft()
                assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 10000))
                device.waitForIdle()
                val deadline = android.os.SystemClock.elapsedRealtime() + 10000
                var landscape = false
                while (!landscape && android.os.SystemClock.elapsedRealtime() < deadline) {
                    activity.onActivity { landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
                    if (!landscape) android.os.SystemClock.sleep(100)
                }
                assertTrue("Activity must complete the rotation", landscape)
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                device.takeScreenshot(File(screenshots, "04-library-landscape.png"))
                var usable = false
                val layoutDeadline = android.os.SystemClock.elapsedRealtime() + 10000
                while (!usable && android.os.SystemClock.elapsedRealtime() < layoutDeadline) {
                    activity.onActivity {
                        usable = it.findViewById<android.view.View>(R.id.recycler).height >= 48 * it.resources.displayMetrics.density
                    }
                    if (!usable) android.os.SystemClock.sleep(100)
                }
                assertTrue("Library must remain usable in landscape", usable)
            } finally { device.setOrientationNatural() }
            device.executeShellCommand("cmd uimode night yes")
            try {
                activity.onActivity { screen ->
                    screen.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler).scrollToPosition(0)
                }
                assertTrue(device.wait(Until.hasObject(By.text("Importar APK")), 20000))
                device.waitForIdle()
                device.takeScreenshot(File(screenshots, "05-library-dark.png"))
            } finally { device.executeShellCommand("cmd uimode night no") }
        }
    }

    @Test fun foregroundCloneSurvivesHomeAndOffersInstallation() {
        CloneService.acknowledge()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val source = context.applicationInfo
        val entry = AppEntry("APK Cloner", context.packageName, "", true, null, source.sourceDir, source.splitSourceDirs)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity { CloneService.start(it, entry, ".serviceclone", "Clon en segundo plano") }
            assertTrue(device.wait(Until.hasObject(By.text("Clonando app")), 10000))
            device.pressHome()
            val deadline = android.os.SystemClock.elapsedRealtime() + 60000
            while ((CloneService.state.value.busy || CloneLibrary(context).list().none { it.packageName.endsWith(".serviceclone") }) &&
                android.os.SystemClock.elapsedRealtime() < deadline && CloneService.state.value.error == null) {
                android.os.SystemClock.sleep(200)
            }
            val operation = CloneService.state.value
            assertNull(operation.error)
            assertFalse(operation.busy)
            val item = operation.completed ?: CloneLibrary(context).list().firstOrNull { it.packageName.endsWith(".serviceclone") }
            assertNotNull("Clone must be committed to Mis APK before offering installation", item)
            created.add(item!!)
            val saved = CloneLibrary(context).list().first { it.id == item.id }
            if (saved.exportUri.startsWith("content:")) exportUri = Uri.parse(saved.exportUri)
            assertNotNull(context.packageManager.getPackageArchiveInfo(CloneLibrary(context).file(item).path, 0))
            device.executeShellCommand("am start -W -n ${context.packageName}/com.apkcloner.app.MainActivity")
            assertTrue(device.wait(Until.hasObject(By.text("Instalar ahora")), 10000))
        }
        CloneService.acknowledge()
    }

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

    @Test fun libraryDisplaysTheApkIconInsteadOfClonerBranding() {
        val fixture = File(context.cacheDir, "foreign-icon.apk")
        val module = com.reandroid.apk.ApkModule.loadApkFile(File(context.applicationInfo.sourceDir))
        try {
            module.apkSignatureBlock = null
            val app = module.androidManifest.applicationElement
            for ((name, id) in listOf("icon" to android.R.attr.icon, "roundIcon" to android.R.attr.roundIcon)) {
                app.getOrCreateAndroidAttribute(name, id).apply {
                    valueType = com.reandroid.arsc.value.ValueType.REFERENCE
                    data = android.R.drawable.ic_menu_camera
                }
            }
            app.getOrCreateAndroidAttribute("label", android.R.attr.label).setValueAsString("Icono de prueba")
            module.refreshManifest()
            module.writeApk(fixture)
        } finally { module.close() }
        val item = try { CloneLibrary(context).import(Uri.fromFile(fixture)) } finally { fixture.delete() }
        created.add(item)
        fun pixels(drawable: android.graphics.drawable.Drawable): android.graphics.Bitmap {
            val bitmap = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, 48, 48)
            drawable.draw(android.graphics.Canvas(bitmap))
            return bitmap
        }
        val expected = pixels(context.getDrawable(android.R.drawable.ic_menu_camera)!!)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            assertTrue(device.wait(Until.hasObject(By.text("Mis APK")), 10000))
            device.findObject(By.text("Mis APK")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Icono de prueba")), 10000))
            var matches = false
            val deadline = android.os.SystemClock.elapsedRealtime() + 10000
            while (!matches && android.os.SystemClock.elapsedRealtime() < deadline) {
                activity.onActivity { screen ->
                    val icon = screen.findViewById<android.widget.ImageView>(R.id.apkIcon)
                    if (icon?.drawable != null) matches = pixels(icon.drawable).sameAs(expected)
                }
                if (!matches) android.os.SystemClock.sleep(100)
            }
            assertTrue("The card must render the icon read from the saved APK", matches)
        }
    }

    @Test fun compatibilityModeFixesHardcodedPackageAndProviderAtLaunch() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
        val source = File(context.cacheDir, "compat-fixture.apk")
        InstrumentationRegistry.getInstrumentation().context.assets.open("compat-fixture.apk").use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        val clonePackage = "com.fixture.compat.clone"
        device.executeShellCommand("pm uninstall $clonePackage")
        val result = CloneManager.runClone(context, AppEntry("Compat Fixture", "com.fixture.compat", "1", true, null,
            source.path, null), ".clone", "Compat Fixture (Clon)", true) { }
        try {
            assertTrue("Compatibility code must have been adapted", result.adaptedStrings >= 2)
            ActivityScenario.launch(MainActivity::class.java).use {
                InstallManager(context).install(result.apkFile, clonePackage)
                val install = device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)install")).enabled(true)), 30000)
                assertNotNull(install)
                install.click()
                val open = device.wait(Until.findObject(By.res(context.packageName, "installOpen").enabled(true)), 30000)
                assertNotNull(open)
                open.click()
                assertTrue("The clone must run despite hardcoded package/provider references in the source",
                    device.wait(Until.hasObject(By.text("Compatibilidad verificada")), 15000))
            }
        } finally {
            result.apkFile.parentFile?.deleteRecursively()
            source.delete()
            device.executeShellCommand("pm uninstall $clonePackage")
        }
    }

    @Test fun cloneCanBeInstalledAndLaunchedAlongsideOriginal() = verifyInstallation(false)
    @Test fun sessionInstallationShowsOpenAndClose() = verifyInstallation(true)

    @Test fun cancelledInstallationShowsAResultAndAlternative() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
        val source = context.applicationInfo
        val result = CloneManager.runClone(context, AppEntry("APK Cloner", context.packageName, "", true, null,
            source.sourceDir, source.splitSourceDirs), ".cancelledclone", "Clon cancelado") { }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                InstallManager(context).install(result.apkFile, result.packageName)
                // Android first shows a staging screen with its own Cancel button. Wait for the real confirmation.
                assertNotNull(device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)install")).enabled(true)), 30000))
                device.waitForIdle()
                val cancel = device.findObject(androidx.test.uiautomator.UiSelector().textMatches("(?i)cancel"))
                assertTrue(cancel.exists())
                cancel.click()
                assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "installStage").text("No se pudo completar la instalación")), 25000))
                assertNotNull(device.findObject(By.text("Instalación alternativa")))
                device.findObject(By.text("Cerrar")).click()
            }
        } finally { result.apkFile.parentFile?.deleteRecursively() }
    }

    private fun verifyInstallation(alternative: Boolean) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val clonePackage = "${context.packageName}.validationclone"
        fun shell(command: String) = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command).use { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
            }
        shell("pm uninstall $clonePackage")
        shell("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
        val source = context.applicationInfo
        val entry = AppEntry("APK Cloner", context.packageName, "1.1.1", true, null,
            source.sourceDir, source.splitSourceDirs)
        val result = CloneManager.runClone(context, entry, ".validationclone", "Mi clon personal") { }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue(device.wait(Until.hasObject(By.text("Aplicaciones")), 10000))
                InstallManager(context).install(result.apkFile, result.packageName, alternative)
                val install = device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)install"))), 30000)
                val diagnostics = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
                device.takeScreenshot(File(diagnostics, "03-install-confirmation.png"))
                device.dumpWindowHierarchy(File(diagnostics, "install-window.xml"))
                val message = context.getSharedPreferences("install", Context.MODE_PRIVATE).getString("message", "no callback")
                assertNotNull("Android confirmation missing; foreground=${device.currentPackageName}; result=$message", install)
                install.click()
                val deadline = android.os.SystemClock.elapsedRealtime() + 30000
                while (!CloneManager.isInstalled(context, clonePackage) && android.os.SystemClock.elapsedRealtime() < deadline) {
                    android.os.SystemClock.sleep(250)
                }
                assertTrue("The clone must install alongside the original", CloneManager.isInstalled(context, clonePackage))
                val info = context.packageManager.getApplicationInfo(clonePackage, 0)
                assertEquals("Mi clon personal", context.packageManager.getApplicationLabel(info).toString())
                assertTrue("Installation screen must show the real result",
                    device.wait(Until.hasObject(By.text("Aplicación instalada")), 20000))
                assertNotNull(device.findObject(By.text("Cerrar")))
                val open = device.wait(Until.findObject(By.res(context.packageName, "installOpen").text("Abrir").enabled(true)), 10000)
                assertNotNull("Must offer to open the installed clone", open)
                open.click()
                assertTrue("The renamed app must launch", device.wait(Until.hasObject(By.pkg(clonePackage)), 15000))
            }
        } finally {
            result.apkFile.parentFile?.deleteRecursively()
            shell("pm uninstall $clonePackage")
        }
    }

}
