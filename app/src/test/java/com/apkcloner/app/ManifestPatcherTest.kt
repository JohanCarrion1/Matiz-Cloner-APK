package com.apkcloner.app

import com.apkcloner.app.core.ClonePipeline
import com.apkcloner.app.core.ManifestPatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestPatcherTest {

    private val oldPkg = "com.example.original"
    private val newPkg = "com.example.original.clone"

    @Test
    fun replacesExactPackageToken() {
        assertEquals(newPkg, ManifestPatcher.replacePackageToken(oldPkg, oldPkg, newPkg))
        assertEquals(
            "$newPkg.provider",
            ManifestPatcher.replacePackageToken("$oldPkg.provider", oldPkg, newPkg)
        )
        assertEquals(
            "$newPkg.PERMISSION_A",
            ManifestPatcher.replacePackageToken("$oldPkg.PERMISSION_A", oldPkg, newPkg)
        )
    }

    @Test
    fun doesNotReplaceInsideLongerSegments() {
        assertEquals(
            "com.example.originality",
            ManifestPatcher.replacePackageToken("com.example.originality", oldPkg, newPkg)
        )
        assertEquals(
            "mycom.example.original",
            ManifestPatcher.replacePackageToken("mycom.example.original", oldPkg, newPkg)
        )
        assertEquals(
            "xcom.example.original.rest",
            ManifestPatcher.replacePackageToken("xcom.example.original.rest", oldPkg, newPkg)
        )
    }

    @Test
    fun replacesMultipleOccurrences() {
        assertEquals(
            "$newPkg.a.$newPkg.b",
            ManifestPatcher.replacePackageToken("$oldPkg.a.$oldPkg.b", oldPkg, newPkg)
        )
    }

    @Test
    fun leavesUnrelatedValuesUntouched() {
        assertEquals("android.permission.CAMERA", ManifestPatcher.replacePackageToken(
            "android.permission.CAMERA", oldPkg, newPkg))
        assertEquals("", ManifestPatcher.replacePackageToken("", oldPkg, newPkg))
    }

    @Test
    fun suffixRegexAcceptsValidSuffixes() {
        val regex = ClonePipeline.SUFFIX_REGEX
        assertTrue(regex.matches(".clone"))
        assertTrue(regex.matches(".miapp2"))
        assertTrue(regex.matches(".A_b9"))
        assertTrue(regex.matches(".x"))
    }

    @Test
    fun suffixRegexRejectsInvalidSuffixes() {
        val regex = ClonePipeline.SUFFIX_REGEX
        assertFalse(regex.matches(""))
        assertFalse(regex.matches("."))
        assertFalse(regex.matches("clone"))
        assertFalse(regex.matches(".mi-app"))
        assertFalse(regex.matches(".2clone"))
        assertFalse(regex.matches("...clone"))
    }

    @Test
    fun resolvesComponentClassesUsingOriginalPackage() {
        assertEquals("$oldPkg.MainActivity", ManifestPatcher.resolveClassName(".MainActivity", oldPkg))
        assertEquals("$oldPkg.App", ManifestPatcher.resolveClassName("App", oldPkg))
        assertEquals("android.app.Application", ManifestPatcher.resolveClassName("android.app.Application", oldPkg))
    }

    @Test
    fun rewritesEveryAuthorityInSemicolonList() {
        assertEquals("$newPkg.a;$newPkg.b;other.provider",
            ManifestPatcher.replacePackageToken("$oldPkg.a;$oldPkg.b;other.provider", oldPkg, newPkg))
    }
}
