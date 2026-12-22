package com.apkcloner.app

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainViewModelTest {
    @Test fun cloneSuffixSkipsBothInstalledAndSavedCopies() {
        val original = "com.example.app"
        assertEquals(".clone3", firstAvailableCloneSuffix(original, setOf("$original.clone2")) { it == "$original.clone" })
        val saved = (2..12).map { "$original.clone$it" }.toSet()
        assertEquals(".clone13", firstAvailableCloneSuffix(original, saved) { it == "$original.clone" })
    }

    @Test fun duplicateKeepsTheOriginalAndIgnoresAnInstalledSibling() {
        val original = AppEntry("Fixture", "com.example.app", "1", true, null, "base.apk", null)
        val sibling = original.copy(packageName = "com.example.app.clone")
        val legacy = SavedApk("id", "Clon anterior", "com.example.app.clone.clone2", 1, 1)
        val known = setOf(sibling.packageName, legacy.packageName)
        assertEquals(original, sourceForDuplicate(legacy, listOf(sibling, original), known))
        assertNull(sourceForDuplicate(legacy.copy(originalPackage = original.packageName), listOf(sibling), known))
    }

    @Test fun userApplicationClassificationUsesSystemFlags() {
        assertTrue(isUserApplication(0))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_SYSTEM))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
    }
}
