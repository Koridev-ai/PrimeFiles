package com.neykoor.files

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object ZipHeader {

    private const val END = 0x06054b50
    private const val END64 = 0x06064b50
    private const val LOCATOR64 = 0x07064b50
    private const val ENTRY = 0x02014b50

    fun isEncrypted(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { scan(it) }
    }.getOrDefault(false)

    private fun read(source: RandomAccessFile, position: Long, size: Int): ByteBuffer {
        val bytes = ByteArray(size)
        source.seek(position)
        source.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun scan(source: RandomAccessFile): Boolean {
        val length = source.length()
        val size = minOf(length, 65557L).toInt()
        if (size < 22) return false
        val tail = read(source, length - size, size)
        val end = (size - 22 downTo 0).firstOrNull { tail.getInt(it) == END } ?: return false
        var count = (tail.getShort(end + 10).toInt() and 0xFFFF).toLong()
        var offset = tail.getInt(end + 16).toLong() and 0xFFFFFFFFL
        if (count == 0xFFFFL || offset == 0xFFFFFFFFL) {
            val locator = read(source, length - size + end - 20, 20)
            if (locator.getInt(0) != LOCATOR64) return false
            val record = read(source, locator.getLong(8), 56)
            if (record.getInt(0) != END64) return false
            count = record.getLong(32)
            offset = record.getLong(48)
        }
        var position = offset
        var index = 0L
        while (index < count) {
            val header = read(source, position, 46)
            if (header.getInt(0) != ENTRY) return false
            if (header.getShort(8).toInt() and 1 != 0) return true
            position += 46 +
                (header.getShort(28).toInt() and 0xFFFF) +
                (header.getShort(30).toInt() and 0xFFFF) +
                (header.getShort(32).toInt() and 0xFFFF)
            index++
        }
        return false
    }
}
