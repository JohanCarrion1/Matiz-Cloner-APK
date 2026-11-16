package com.apkcloner.app.core

import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class CloneException(message: String, cause: Throwable? = null) : Exception(message, cause)

class ZipAligner {

    private class Rec(
        val nameBytes: ByteArray,
        val method: Int,
        val dosTime: Int,
        val dosDate: Int,
        val crc: Long,
        var csize: Long,
        val usize: Long,
        var lho: Int,
        var extra: ByteArray
    )

    fun align(input: File, output: File) {
        if (output.exists()) output.delete()
        val records = mutableListOf<Rec>()

        // Only metadata stays in RAM. Large DEX/assets/native libraries are streamed through disk.
        val payload = File.createTempFile("align-payload-", ".tmp", output.absoluteFile.parentFile)
        try {
            FileOutputStream(output).use { fos ->
                val out = DataOutputStream(fos)
                var offset = 0L
                ZipFile(input).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory || isSignatureEntry(entry.name)) continue
                        val method = if (isLibrary(entry.name) || entry.method == ZipEntry.STORED)
                            ZipEntry.STORED else ZipEntry.DEFLATED
                        val crc = CRC32()
                        var size = 0L
                        val deflater = if (method == ZipEntry.DEFLATED) Deflater(Deflater.DEFAULT_COMPRESSION, true) else null
                        try {
                            payload.outputStream().buffered().use { fileOut ->
                                val target = if (deflater != null) DeflaterOutputStream(fileOut, deflater) else fileOut
                                zip.getInputStream(entry).use { source ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val count = source.read(buffer)
                                        if (count < 0) break
                                        crc.update(buffer, 0, count)
                                        target.write(buffer, 0, count)
                                        size += count
                                    }
                                }
                                if (target is DeflaterOutputStream) target.finish()
                            }
                        } finally { deflater?.end() }
                        check(entry.size < 0 || size == entry.size) { "Entrada ZIP truncada: ${entry.name}" }
                        check(entry.crc < 0 || crc.value == entry.crc) { "CRC incorrecto: ${entry.name}" }
                        val (date, time) = toDosTime(entry.time)
                        val rec = Rec(entry.name.toByteArray(Charsets.UTF_8), method, time, date,
                            crc.value, payload.length(), size, offset.toInt(), entry.extra ?: ByteArray(0))
                        val alignment = if (isLibrary(entry.name)) 16384 else 4
                        val base = offset + 30L + rec.nameBytes.size + rec.extra.size
                        var pad = ((alignment - base % alignment) % alignment).toInt()
                        if (pad in 1..3) pad += alignment
                        if (pad > 0) {
                            val field = ByteArray(pad)
                            field[2] = ((pad - 4) and 0xff).toByte()
                            field[3] = (((pad - 4) shr 8) and 0xff).toByte()
                            rec.extra += field
                        }
                        check(rec.extra.size <= 65535 && records.size < 65535) { "APK excede los límites ZIP" }
                        writeLocalHeader(out, rec)
                        payload.inputStream().use { it.copyTo(out, 64 * 1024) }
                        records.add(rec)
                        offset += 30L + rec.nameBytes.size + rec.extra.size + rec.csize
                        check(offset <= 0xffffffffL && size <= 0xffffffffL) { "APK demasiado grande" }
                    }
                }
                if (records.isEmpty()) throw CloneException("APK sin entradas: $input")
                val cdStart = offset.toInt()
                for (rec in records) writeCentralHeader(out, rec)
                val cdSize = records.sumOf { 46 + it.nameBytes.size + it.extra.size }
                writeEocd(out, records.size, cdSize, cdStart)
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally { payload.delete() }
    }


    private fun wShort(out: DataOutputStream, v: Int) {
        out.writeByte(v and 0xff)
        out.writeByte((v shr 8) and 0xff)
    }

    private fun wInt(out: DataOutputStream, v: Int) {
        out.writeByte(v and 0xff)
        out.writeByte((v shr 8) and 0xff)
        out.writeByte((v shr 16) and 0xff)
        out.writeByte((v shr 24) and 0xff)
    }

    private fun writeLocalHeader(out: DataOutputStream, rec: Rec) {
        wInt(out, 0x04034b50)
        wShort(out, 20)
        wShort(out, flags(rec))
        wShort(out, rec.method)
        wShort(out, rec.dosTime)
        wShort(out, rec.dosDate)
        wInt(out, rec.crc.toInt())
        wInt(out, rec.csize.toInt())
        wInt(out, rec.usize.toInt())
        wShort(out, rec.nameBytes.size)
        wShort(out, rec.extra.size)
        out.write(rec.nameBytes)
        out.write(rec.extra)
    }

    private fun writeCentralHeader(out: DataOutputStream, rec: Rec) {
        wInt(out, 0x02014b50)
        wShort(out, 20)
        wShort(out, 20)
        wShort(out, flags(rec))
        wShort(out, rec.method)
        wShort(out, rec.dosTime)
        wShort(out, rec.dosDate)
        wInt(out, rec.crc.toInt())
        wInt(out, rec.csize.toInt())
        wInt(out, rec.usize.toInt())
        wShort(out, rec.nameBytes.size)
        wShort(out, rec.extra.size)
        wShort(out, 0)
        wShort(out, 0)
        wShort(out, 0)
        wInt(out, 0)
        wInt(out, rec.lho)
        out.write(rec.nameBytes)
        out.write(rec.extra)
    }

    private fun writeEocd(out: DataOutputStream, count: Int, cdSize: Int, cdStart: Int) {
        wInt(out, 0x06054b50)
        wShort(out, 0)
        wShort(out, 0)
        wShort(out, count)
        wShort(out, count)
        wInt(out, cdSize)
        wInt(out, cdStart)
        wShort(out, 0)
    }

    private fun flags(rec: Rec): Int {
        val name = String(rec.nameBytes, Charsets.UTF_8)
        return if (rec.nameBytes.size != name.length) 0x800 else 0
    }

    private fun isLibrary(name: String): Boolean =
        name.startsWith("lib/") && name.endsWith(".so")

    private fun toDosTime(millis: Long): Pair<Int, Int> {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = if (millis > 0) millis else 0L
        val year = (cal.get(Calendar.YEAR) - 1980).coerceIn(0, 127)
        val date = (year shl 9) or ((cal.get(Calendar.MONTH) + 1) shl 5) or
            cal.get(Calendar.DAY_OF_MONTH)
        val time = (cal.get(Calendar.HOUR_OF_DAY) shl 11) or
            (cal.get(Calendar.MINUTE) shl 5) or
            (cal.get(Calendar.SECOND) / 2)
        return date to time
    }

    companion object {
        fun isSignatureEntry(name: String): Boolean {
            val upper = name.uppercase()
            if (!upper.startsWith("META-INF/")) return false
            return upper.endsWith(".SF") || upper.endsWith(".RSA") ||
                upper.endsWith(".DSA") || upper.endsWith(".EC") ||
                upper.endsWith("MANIFEST.MF")
        }
    }
}
