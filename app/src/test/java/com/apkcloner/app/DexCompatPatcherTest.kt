package com.apkcloner.app

import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.core.CloneSigner
import com.apkcloner.app.core.DexCompatPatcher
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class DexCompatPatcherTest {
    private val identifiers = mapOf("com.fixture.compat" to "com.fixture.compat.clone", "com.sdk.fixed" to "com.sdk.fixed.com.fixture.compat.clone")
    @Test fun changesKnownIdentifiersAndUrisWithoutChangingClassNames() {
        val patcher = DexCompatPatcher(identifiers)
        assertEquals("com.fixture.compat.clone", patcher.rewriteString("com.fixture.compat"))
        assertEquals("content://com.sdk.fixed.com.fixture.compat.clone/items?q=1", patcher.rewriteString("content://com.sdk.fixed/items?q=1"))
        assertEquals("com.fixture.compat.MainActivity", patcher.rewriteString("com.fixture.compat.MainActivity"))
        assertEquals("Lcom/fixture/compat/MainActivity;", patcher.rewriteString("Lcom/fixture/compat/MainActivity;"))
        assertEquals("com.sdk.fixed.extra", patcher.rewriteString("com.sdk.fixed.extra"))
    }
    @Test fun rewritesRealDexAndProducesAVerifiedClone() {
        val root = File("build/test-work/dex-compat").apply { deleteRecursively(); mkdirs() }
        try {
            val signer = CloneSigner(File("src/main/assets/cloner.keystore").readBytes(), "cloner123".toCharArray(), "cloner", "cloner123".toCharArray())
            val result = ClonePipeline(root, signer).clone(listOf(File("build/generated/compat-assets/compat-fixture.apk")),
                "com.fixture.compat", ".clone", "Fixture", "Fixture clon") { }
            assertTrue(result.adaptedStrings >= 2)
            val dexFile = File(root, "check.dex")
            ZipFile(result.apkFile).use { zip -> zip.getInputStream(zip.getEntry("classes.dex")).use { source -> dexFile.outputStream().use { source.copyTo(it) } } }
            val dex = DexFileFactory.loadDexFile(dexFile, Opcodes.getDefault())
            val strings = dex.stringReferences.map { it.string }.toSet()
            assertTrue(strings.contains("com.fixture.compat.clone"))
            assertTrue(strings.contains("content://com.sdk.fixed.com.fixture.compat.clone/items"))
            assertTrue(strings.contains("com.fixture.compat.MainActivity"))
            assertTrue(dex.classes.any { it.type == "Lcom/fixture/compat/MainActivity;" })
            assertTrue(com.android.apksig.ApkVerifier.Builder(result.apkFile).build().verify().isVerified)
        } finally { root.deleteRecursively() }
    }
}
