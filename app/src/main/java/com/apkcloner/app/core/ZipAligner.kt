package com.apkcloner.app.core

import java.io.ByteArrayOutputStream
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
        var extra: ByteArray,
        val data: ByteArray
    )

    fun align(input: File, output: File) {
        if (output.exists()) output.delete()
        val records = mutableListOf<Rec>()

        ZipFile(input).use { zip ->
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                if (entry.isDirectory || isSignatureEntry(entry.name)) continue
                val raw = zip.getInputStream(entry).use { it.readBytes() }
                val isLib = isLibrary(entry.name)
                val (dosDate, dosTime) = toDosTime(entry.time)
                val crc = CRC32().apply { update(raw) }.value
                if (isLib) {
                    records.add(
                        Rec(
                            nameBytes = entry.name.toByteArray(Charsets.UTF_8),
                            method = ZipEntry.STORED,
                            dosTime = dosTime,
                            dosDate = dosDate,
                            crc = crc,
                            csize = raw.size.toLong(),
                            usize = raw.size.toLong(),
                            lho = 0,
                            extra = entry.extra ?: ByteArray(0),
                            data = raw
                        )
                    )
                } else {
                    val method =
                        if (entry.method == ZipEntry.STORED) ZipEntry.STORED else ZipEntry.DEFLATED
                    val payload =
                        if (method == ZipEntry.STORED) raw else deflate(raw)
                    records.add(
                        Rec(
                            nameBytes = entry.name.toByteArray(Charsets.UTF_8),
                            method = method,
                            dosTime = dosTime,
                            dosDate = dosDate,
                            crc = crc,
                            csize = payload.size.toLong(),
                            usize = raw.size.toLong(),
                            lho = 0,
                            extra = entry.extra ?: ByteArray(0),
                            data = if (method == ZipEntry.STORED) raw else payload
                        )
                    )
                }
            }
        }
        if (records.isEmpty()) throw CloneException("APK sin entradas: $input")

        var offset = 0L
        for (rec in records) {
            rec.lho = offset.toInt()
            val align = if (isLibrary(String(rec.nameBytes, Charsets.UTF_8))) 16384 else 4
            val base = offset + 30L + rec.nameBytes.size + rec.extra.size
            var pad = (align - (base % align).toInt()) % align
            if (pad in 1..3) pad += align
            if (pad > 0) {
                val field = ByteArray(pad)
                field[0] = 0
                field[1] = 0
                val size = pad - 4
                field[2] = (size and 0xff).toByte()
                field[3] = ((size shr 8) and 0xff).toByte()
                rec.extra = rec.extra + field
            }
            offset += 30L + rec.nameBytes.size + rec.extra.size + rec.csize
        }

        FileOutputStream(output).use { fos ->
            val out = DataOutputStream(fos)
            for (rec in records) {
                writeLocalHeader(out, rec)
                out.write(rec.data)
            }
            val cdStart = offset.toInt()
            for (rec in records) writeCentralHeader(out, rec)
            val cdSize = records.sumOf { 46 + it.nameBytes.size + it.extra.size }
            writeEocd(out, records.size, cdSize, cdStart)
        }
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

    private fun deflate(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream(data.size / 2)
        DeflaterOutputStream(bos, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use {
            it.write(data)
        }
        return bos.toByteArray()
    }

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
