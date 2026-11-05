package com.apkcloner.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object TestZipUtil {

    fun dataOffset(apk: File, entryName: String): Long? {
        RandomAccessFile(apk, "r").use { r ->
            val fileLen = r.length()
            if (fileLen < 22) return null
            val tail = ByteArray(minOf(fileLen, 65557L).toInt())
            r.seek(fileLen - tail.size)
            r.readFully(tail)
            var eocd = -1
            for (i in tail.size - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                    tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                ) {
                    eocd = i
                    break
                }
            }
            if (eocd < 0) return null
            val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
            val cdSize = buf.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
            val cdOffset = buf.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
            val cdBytes = ByteArray(cdSize.toInt())
            r.seek(cdOffset)
            r.readFully(cdBytes)
            val cd = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 0
            while (pos + 46 <= cdBytes.size) {
                if (cd.getInt(pos) != 0x02014B50) break
                val nameLen = cd.getInt(pos + 28) and 0xFFFF
                val extraLen = cd.getInt(pos + 30) and 0xFFFF
                val commentLen = cd.getInt(pos + 32) and 0xFFFF
                val localOffset = cd.getInt(pos + 42).toLong() and 0xFFFFFFFFL
                val name = String(cdBytes, pos + 46, nameLen, Charsets.UTF_8)
                if (name == entryName) {
                    val header = ByteArray(30)
                    r.seek(localOffset)
                    r.readFully(header)
                    val lh = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                    if (lh.getInt(0) != 0x04034B50) return null
                    val lens = lh.getInt(26)
                    val lNameLen = lens and 0xFFFF
                    val lExtraLen = (lens ushr 16) and 0xFFFF
                    return localOffset + 30L + lNameLen + lExtraLen
                }
                pos += 46 + nameLen + extraLen + commentLen
            }
        }
        return null
    }
}
