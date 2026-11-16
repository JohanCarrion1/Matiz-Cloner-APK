package com.apkcloner.app

import com.apkcloner.app.core.ZipAligner
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ZipAlignerTest {

    @Test
    fun alignsLargeEntriesWith48MbHeap() {
        val dir = File("build/test-work/large-align").apply { mkdirs() }
        val input = File(dir, "large.apk")
        val output = File(dir, "aligned.apk")
        try {
            java.util.zip.ZipOutputStream(input.outputStream().buffered()).use { zip ->
                for (name in listOf("classes.dex", "lib/arm64-v8a/liblarge.so")) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    val buffer = ByteArray(64 * 1024) { (it % 251).toByte() }
                    repeat(1536) { zip.write(buffer) } // 96 MiB per entry; larger than the child JVM heap.
                    zip.closeEntry()
                }
            }
            val classpath = listOf(ZipAlignerMemoryProbe::class.java, ZipAligner::class.java,
                kotlin.Unit::class.java).map { File(it.protectionDomain.codeSource.location.toURI()).path }
                .distinct().joinToString(File.pathSeparator)
            val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path,
                "-Xmx48m", "-cp", classpath, ZipAlignerMemoryProbe::class.java.name,
                input.absolutePath, output.absolutePath).redirectErrorStream(true).start()
            val log = process.inputStream.bufferedReader().readText()
            org.junit.Assert.assertEquals(log, 0, process.waitFor())
            assertTrue(TestZipUtil.dataOffset(output, "lib/arm64-v8a/liblarge.so")!! % 16384L == 0L)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun alignsLibEntriesTo16kAndOthersTo4() {
        val out = File("build/test-work/aligner-out.apk")
        out.parentFile.mkdirs()
        out.delete()
        ZipAligner().align(File("build/generated/fixtures/base.apk"), out)
        assertTrue(out.exists())

        val so = TestZipUtil.dataOffset(out, "lib/arm64-v8a/libfixture.so")
        assertNotNull("entrada .so no encontrada", so)
        assertTrue("so offset=$so", so!! % 16384L == 0L)

        val arsc = TestZipUtil.dataOffset(out, "resources.arsc")
        assertNotNull("resources.arsc no encontrado", arsc)
        assertTrue("arsc offset=$arsc", arsc!! % 4L == 0L)
    }
}

/** Separate process proves the aligner does not retain APK payloads in the Java heap. */
object ZipAlignerMemoryProbe {
    @JvmStatic fun main(args: Array<String>) {
        ZipAligner().align(File(args[0]), File(args[1]))
        java.util.zip.ZipFile(File(args[1])).use { zip ->
            for (name in listOf("classes.dex", "lib/arm64-v8a/liblarge.so")) {
                val entry = zip.getEntry(name)
                check(entry.size == 96L * 1024 * 1024)
                val crc = java.util.zip.CRC32()
                var total = 0L
                zip.getInputStream(entry).use { input ->
                    val bytes = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(bytes)
                        if (count < 0) break
                        crc.update(bytes, 0, count)
                        total += count
                    }
                }
                check(total == entry.size && crc.value == entry.crc)
            }
        }
    }
}
