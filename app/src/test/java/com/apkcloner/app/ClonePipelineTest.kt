package com.apkcloner.app

import com.android.apksig.ApkVerifier
import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.core.CloneSigner
import com.reandroid.apk.ApkModule
import com.reandroid.app.AndroidManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClonePipelineTest {

    private val fixtures = File("build/generated/fixtures")

    private fun signer() = CloneSigner(
        File("src/main/assets/cloner.keystore").readBytes(),
        "cloner123".toCharArray(),
        "cloner",
        "cloner123".toCharArray()
    )

    private fun workDir(name: String): File =
        File("build/test-work", name).apply {
            deleteRecursively()
            mkdirs()
        }

    private fun runClone(
        workName: String,
        sources: List<File>,
        originalPackage: String = "com.example.original",
        originalLabel: String = "Fixture App"
    ): ClonePipeline.Result {
        return ClonePipeline(workDir(workName), signer()).clone(
            sourceApks = sources,
            originalPackage = originalPackage,
            suffix = ".clone",
            originalLabel = originalLabel
        ) { }
    }

    @Test
    fun cloneSameFixtureFourTimesWithDistinctPackages() {
        val source = listOf(File(fixtures, "base.apk"))
        val original = "com.example.original"
        val reserved = linkedSetOf<String>()
        repeat(4) { index ->
            val suffix = firstAvailableCloneSuffix(original, reserved) { false }
            val result = ClonePipeline(workDir("multiple-$index"), signer()).clone(
                source, original, suffix, "Fixture App", adaptCode = false
            ) { }
            assertEquals(original + suffix, result.packageName)
            assertTrue(reserved.add(result.packageName))
            assertTrue(ApkVerifier.Builder(result.apkFile).build().verify().isVerified)
        }
        assertEquals(setOf("$original.clone", "$original.clone2", "$original.clone3", "$original.clone4"), reserved)
    }

    @Test
    fun cloneSingleApkPatchesManifestAndSigns() {
        val result = runClone("single", listOf(File(fixtures, "base.apk")))
        assertEquals("com.example.original.clone", result.packageName)
        assertEquals("Fixture App (Clon)", result.label)
        assertTrue(result.apkFile.exists())
        assertTrue(result.apkFile.length() > 0)

        val module = ApkModule.loadApkFile(result.apkFile)
        try {
            val manifest = module.androidManifest
            assertNotNull(manifest)
            assertEquals("com.example.original.clone", manifest.packageName)

            val root = manifest.manifestElement
            assertNull(root.searchAttributeByName("sharedUserId"))
            assertNull(root.searchAttributeByName("isSplitRequired"))
            assertNull(root.searchAttributeByResourceId(AndroidManifest.ID_isSplitRequired))

            val app = manifest.applicationElement
            assertNotNull(app)
            assertNull(app.searchAttributeByName("testOnly"))
            val label = app.searchAttributeByResourceId(AndroidManifest.ID_label)
            assertNotNull(label)
            assertEquals("Fixture App (Clon)", label.valueAsString)

            var providerAuthorities: String? = null
            var permissionName: String? = null
            var usesPermissionName: String? = null
            var queriesPackage: String? = null
            var activityName: String? = null
            var activityPermission: String? = null
            var sawMetaData = false

            val iterator = manifest.recursiveElements()
            while (iterator.hasNext()) {
                val element = iterator.next()
                when (element.name) {
                    "provider" -> providerAuthorities =
                        element.searchAttributeByName(AndroidManifest.NAME_authorities)?.valueAsString
                    "permission" -> permissionName =
                        element.searchAttributeByResourceId(AndroidManifest.ID_name)?.valueAsString
                    "uses-permission" -> usesPermissionName =
                        element.searchAttributeByResourceId(AndroidManifest.ID_name)?.valueAsString
                    "package" -> queriesPackage =
                        element.searchAttributeByName(AndroidManifest.NAME_name)?.valueAsString
                    "activity" -> {
                        activityName =
                            element.searchAttributeByName(AndroidManifest.NAME_name)?.valueAsString
                        activityPermission =
                            element.searchAttributeByName("permission")?.valueAsString
                    }
                    "meta-data" -> sawMetaData = true
                }
            }

            assertEquals("com.example.original.clone.provider", providerAuthorities)
            assertEquals("com.example.original.clone.PERMISSION_A", permissionName)
            assertEquals("com.example.original.clone.PERMISSION_A", usesPermissionName)
            assertEquals("com.example.original.clone", queriesPackage)
            assertEquals("com.example.original.MainActivity", activityName)
            assertEquals("com.example.original.clone.PERMISSION_A", activityPermission)
            assertTrue("meta-data de Play debe eliminarse", !sawMetaData)

            assertTrue("Debe llevar firma v1 (nueva)", hasV1Signature(result.apkFile))
            val soOffset = TestZipUtil.dataOffset(result.apkFile, "lib/arm64-v8a/libfixture.so")
            assertNotNull(soOffset)
            assertTrue("lib/*.so offset=$soOffset debe ser múltiplo de 16384",
                soOffset!! % 16384L == 0L)
        } finally {
            module.close()
        }

        val verify = ApkVerifier.Builder(result.apkFile)
            .setMinCheckedPlatformVersion(23)
            .build()
            .verify()
        assertTrue("APK debe verificar: ${verify.errors}", verify.isVerified)
        val v1Signers = verify.v1SchemeSigners
        assertTrue(
            "v1=${verify.isVerifiedUsingV1Scheme} signers=${v1Signers.size} " +
                "v1errors=${v1Signers.flatMap { it.errors }} " +
                "warnings=${verify.warnings}",
            verify.isVerifiedUsingV1Scheme
        )
        assertTrue(verify.isVerifiedUsingV2Scheme)
    }

    @Test
    fun cloneMergesSplitApks() {
        val sources = listOf(File(fixtures, "base.apk"), File(fixtures, "split.apk"))
        val result = runClone("merge", sources)

        val module = ApkModule.loadApkFile(result.apkFile)
        try {
            val manifest = module.androidManifest
            assertEquals("com.example.original.clone", manifest.packageName)

            var sawUsesFeature = false
            val iterator = manifest.recursiveElements()
            while (iterator.hasNext()) {
                val element = iterator.next()
                if (element.name == "uses-feature") sawUsesFeature = true
            }
            assertTrue("El split debe aportar <uses-feature>", sawUsesFeature)

            val app = manifest.applicationElement
            val label = app.searchAttributeByResourceId(AndroidManifest.ID_label)
            assertEquals("Fixture App (Clon)", label.valueAsString)
        } finally {
            module.close()
        }

        val verify = ApkVerifier.Builder(result.apkFile).build().verify()
        assertTrue("APK fusionado debe verificar: ${verify.errors}", verify.isVerified)
    }

    @Test
    fun cloneRealAppIfPresent() {
        val real = File("build/outputs/apk/debug/app-debug.apk")
        org.junit.Assume.assumeTrue("app-debug.apk no disponible aún", real.exists())
        val result = runClone("real", listOf(real), "com.apkcloner.app", "APK Cloner")

        val module = ApkModule.loadApkFile(result.apkFile)
        try {
            val manifest = module.androidManifest
            assertEquals("com.apkcloner.app.clone", manifest.packageName)
            val label = manifest.applicationElement
                .searchAttributeByResourceId(AndroidManifest.ID_label)
            assertNotNull(label)
            assertEquals("APK Cloner (Clon)", label.valueAsString)
        } finally {
            module.close()
        }

        val verify = ApkVerifier.Builder(result.apkFile).build().verify()
        assertTrue("APK real debe verificar: ${verify.errors}", verify.isVerified)
        assertTrue(verify.isVerifiedUsingV2Scheme)
    }


    @Test
    fun customNameReachesApplicationActivitiesAndAliases() {
        val result = ClonePipeline(workDir("custom"), signer()).clone(
            listOf(File(fixtures, "base.apk")), "com.example.original", ".work",
            "Fixture App", "WhatsApp Trabajo") { }
        assertEquals("WhatsApp Trabajo", result.label)
        val module = ApkModule.loadApkFile(result.apkFile)
        try {
            val manifest = module.androidManifest
            assertEquals("com.example.original.work", manifest.packageName)
            assertEquals("com.example.original.FixtureApp",
                manifest.applicationElement.searchAttributeByName("name").valueAsString)
            val elements = manifest.recursiveElements()
            while (elements.hasNext()) {
                val element = elements.next()
                if (element.name in listOf("application", "activity", "activity-alias")) {
                    assertEquals("WhatsApp Trabajo", element.searchAttributeByName("label").valueAsString)
                }
                if (element.name == "activity-alias") {
                    assertEquals("com.example.original.MainActivity", element.searchAttributeByName("targetActivity").valueAsString)
                }
            }
            assertNull(manifest.applicationElement.searchAttributeByName("isSplitRequired"))
        } finally { module.close() }
        assertTrue(ApkVerifier.Builder(result.apkFile).build().verify().isVerified)
    }

    @Test fun namespacesSdkProvidersAndCustomPermissionsThatDoNotUseTheAppPackage() {
        val input = File(workDir("sdk-input"), "sdk.apk")
        val module = ApkModule.loadApkFile(File(fixtures, "base.apk"))
        try {
            val elements = module.androidManifest.recursiveElements()
            while (elements.hasNext()) {
                val element = elements.next()
                when (element.name) {
                    "provider" -> element.searchAttributeByName("authorities").setValueAsString("com.sdk.provider;com.example.original.provider")
                    "permission", "uses-permission" -> element.searchAttributeByName("name").setValueAsString("com.sdk.PRIVATE")
                    "activity" -> element.searchAttributeByName("permission").setValueAsString("com.sdk.PRIVATE")
                }
            }
            module.refreshManifest()
            module.writeApk(input)
        } finally { module.close() }
        val result = runClone("sdk-identifiers", listOf(input))
        val output = ApkModule.loadApkFile(result.apkFile)
        try {
            val elements = output.androidManifest.recursiveElements()
            while (elements.hasNext()) {
                val element = elements.next()
                when (element.name) {
                    "provider" -> assertEquals("com.sdk.provider.com.example.original.clone;com.example.original.clone.provider",
                        element.searchAttributeByName("authorities").valueAsString)
                    "permission", "uses-permission" -> assertEquals("com.sdk.PRIVATE.com.example.original.clone",
                        element.searchAttributeByName("name").valueAsString)
                    "activity" -> assertEquals("com.sdk.PRIVATE.com.example.original.clone",
                        element.searchAttributeByName("permission").valueAsString)
                }
            }
        } finally { output.close() }
        assertTrue(ApkVerifier.Builder(result.apkFile).build().verify().isVerified)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankCustomName() {
        ClonePipeline(workDir("blank"), signer()).clone(listOf(File(fixtures, "base.apk")),
            "com.example.original", ".clone", "Fixture App", "   ") { }
    }

    private fun hasV1Signature(apk: File): Boolean {
        java.util.zip.ZipFile(apk).use { zip ->
            val names = zip.entries().toList().map { it.name.uppercase() }
            return names.any {
                it.startsWith("META-INF/") &&
                    (it.endsWith(".SF") || it.endsWith(".RSA") || it.endsWith(".DSA") ||
                        it.endsWith(".EC") || it.endsWith("MANIFEST.MF"))
            }
        }
    }

}
