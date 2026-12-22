package com.apkcloner.app

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainViewModelTest {
    @Test fun userApplicationClassificationUsesSystemFlags() {
        assertTrue(isUserApplication(0))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_SYSTEM))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        assertFalse(isUserApplication(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
    }
}
