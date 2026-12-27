package com.nemotex.app.data.theme

/**
 * Minimal WebP header validation. Checks the real RIFF/WEBP container and
 * reads the canvas size from VP8, VP8L or VP8X chunks. This does not trust
 * file extensions or manifest values.
 */
object ThemeWebp {
    fun isWebp(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        if (bytes[0] != 0x52.toByte() || bytes[1] != 0x49.toByte() ||
            bytes[2] != 0x46.toByte() || bytes[3] != 0x46.toByte() ||
            bytes[8] != 0x57.toByte() || bytes[9] != 0x45.toByte() ||
            bytes[10] != 0x42.toByte() || bytes[11] != 0x50.toByte()
        ) {
            return false
        }
        val riffSize = u32(bytes, 4)
        return riffSize >= 4L && riffSize + 8L <= bytes.size.toLong()
    }

    fun dimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (!isWebp(bytes)) return null
        var offset = 12
        var fallback: Pair<Int, Int>? = null
        while (offset + 8 <= bytes.size) {
            val fourCc = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = u32(bytes, offset + 4)
            if (size < 0 || size > Int.MAX_VALUE) return null
            val dataStart = offset + 8
            val dataEnd = dataStart + size.toInt()
            if (dataEnd > bytes.size) return null
            when (fourCc) {
                "VP8 " -> {
                    if (size >= 10L) {
                        val data = dataStart
                        val keyFrame = bytes[data + 3] == 0x9D.toByte() &&
                            bytes[data + 4] == 0x01.toByte() &&
                            bytes[data + 5] == 0x2A.toByte()
                        if (keyFrame) {
                            val w = u16(bytes, data + 6) and 0x3FFF
                            val h = u16(bytes, data + 8) and 0x3FFF
                            if (w > 0 && h > 0) return w to h
                        }
                    }
                }
                "VP8L" -> {
                    if (size >= 5L && bytes[dataStart] == 0x2F.toByte()) {
                        val bits = u32(bytes, dataStart + 1)
                        val w = ((bits and 0x3FFFL).toInt()) + 1
                        val h = (((bits ushr 14) and 0x3FFFL).toInt()) + 1
                        if (w > 0 && h > 0) return w to h
                    }
                }
                "VP8X" -> {
                    if (size >= 10L) {
                        val w = (bytes[dataStart + 4].toInt() and 0xFF) or
                            ((bytes[dataStart + 5].toInt() and 0xFF) shl 8) or
                            ((bytes[dataStart + 6].toInt() and 0xFF) shl 16)
                        val h = (bytes[dataStart + 7].toInt() and 0xFF) or
                            ((bytes[dataStart + 8].toInt() and 0xFF) shl 8) or
                            ((bytes[dataStart + 9].toInt() and 0xFF) shl 16)
                        val result = (w + 1) to (h + 1)
                        if (fallback == null) fallback = result
                    }
                }
            }
            var next = dataEnd + (size.toInt() and 1)
            if (next <= offset) return fallback
            offset = next
        }
        return fallback
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Long {
        return (u16(bytes, offset).toLong()) or
            (u16(bytes, offset + 2).toLong() shl 16)
    }
}
