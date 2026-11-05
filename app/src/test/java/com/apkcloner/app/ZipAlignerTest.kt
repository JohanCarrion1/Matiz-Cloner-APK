package com.apkcloner.app

import com.apkcloner.app.core.ZipAligner
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ZipAlignerTest {

    @Test
    fun alignsLibEntriesTo16kAndOthersTo4() {
        val out = File("build/test-work/aligner-out.apk")
        out.parentFile.mkdirs()
        out.delete()
        ZipAligner().align(File("src/test/resources/fixtures/base.apk"), out)
        assertTrue(out.exists())

        val so = TestZipUtil.dataOffset(out, "lib/arm64-v8a/libfixture.so")
        assertNotNull("entrada .so no encontrada", so)
        assertTrue("so offset=$so", so!! % 16384L == 0L)

        val arsc = TestZipUtil.dataOffset(out, "resources.arsc")
        assertNotNull("resources.arsc no encontrado", arsc)
        assertTrue("arsc offset=$arsc", arsc!! % 4L == 0L)
    }
}
