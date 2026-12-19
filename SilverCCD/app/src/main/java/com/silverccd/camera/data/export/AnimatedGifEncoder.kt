package com.silverccd.camera.data.export

import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Pure-Kotlin looping GIF89a encoder with a uniform 6x7x6 RGB palette (252 colors)
 * and standard variable-width LZW compression. Zero external dependencies.
 */
object AnimatedGifEncoder {

    private const val R_LEVELS = 6
    private const val G_LEVELS = 7
    private const val B_LEVELS = 6
    private const val PALETTE_ENTRIES = 256

    private val globalPaletteRgb: ByteArray by lazy {
        val out = ByteArray(PALETTE_ENTRIES * 3)
        var idx = 0
        for (ri in 0 until R_LEVELS) {
            val r = ((ri * 255f) / (R_LEVELS - 1)).roundToInt()
            for (gi in 0 until G_LEVELS) {
                val g = ((gi * 255f) / (G_LEVELS - 1)).roundToInt()
                for (bi in 0 until B_LEVELS) {
                    val b = ((bi * 255f) / (B_LEVELS - 1)).roundToInt()
                    out[idx++] = r.toByte()
                    out[idx++] = g.toByte()
                    out[idx++] = b.toByte()
                }
            }
        }
        out
    }

    fun encodeLoopingGif(
        framesArgb: List<IntArray>,
        width: Int,
        height: Int,
        frameDelayMs: Int = 130
    ): ByteArray {
        require(framesArgb.isNotEmpty()) { "At least one frame is required" }
        require(width in 1..65535 && height in 1..65535) { "Invalid GIF dimensions" }

        val out = ByteArrayOutputStream(framesArgb.size * width * height / 2)
        // Header
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // Logical Screen Descriptor
        writeShortLE(out, width)
        writeShortLE(out, height)
        out.write(0xF7) // Global Color Table flag=1, color res=7, sort=0, size=7 (256 colors)
        out.write(0x00) // Background color index
        out.write(0x00) // Pixel aspect ratio
        // Global Color Table (256 * 3 bytes)
        out.write(globalPaletteRgb)

        // NETSCAPE 2.0 Application Extension for infinite looping
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShortLE(out, 0) // loop count 0 = infinite
        out.write(0)

        val delayCs = (frameDelayMs / 10).coerceIn(2, 65535)
        val indexed = ByteArray(width * height)

        for (argb in framesArgb) {
            // Graphic Control Extension
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            out.write(0x04) // disposal = do not dispose
            writeShortLE(out, delayCs)
            out.write(0) // transparent index (unused)
            out.write(0)

            // Image Descriptor
            out.write(0x2C)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeShortLE(out, width)
            writeShortLE(out, height)
            out.write(0x00) // use global color table

            // Quantize ARGB pixels with gentle ordered Bayer 2x2 dithering
            for (y in 0 until height) {
                val row = y * width
                val yOdd = y and 1
                for (x in 0 until width) {
                    val c = argb[row + x]
                    val dither = when ((yOdd shl 1) or (x and 1)) {
                        0 -> -8
                        1 -> 4
                        2 -> 8
                        else -> -4
                    }
                    val r = (((c shr 16) and 0xFF) + dither).coerceIn(0, 255)
                    val g = (((c shr 8) and 0xFF) + dither).coerceIn(0, 255)
                    val b = ((c and 0xFF) + dither).coerceIn(0, 255)
                    val ri = (r * (R_LEVELS - 1) + 127) / 255
                    val gi = (g * (G_LEVELS - 1) + 127) / 255
                    val bi = (b * (B_LEVELS - 1) + 127) / 255
                    indexed[row + x] = ((ri * G_LEVELS + gi) * B_LEVELS + bi).toByte()
                }
            }

            // LZW Minimum Code Size = 8
            out.write(8)
            val compressed = lzwCompress(indexed, minCodeSize = 8)
            var offset = 0
            while (offset < compressed.size) {
                val chunk = minOf(255, compressed.size - offset)
                out.write(chunk)
                out.write(compressed, offset, chunk)
                offset += chunk
            }
            out.write(0x00) // block terminator
        }

        // GIF Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private fun lzwCompress(data: ByteArray, minCodeSize: Int): ByteArray {
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var nextCode = eoiCode + 1
        val maxTableSize = 4096

        val out = ByteArrayOutputStream(data.size)
        var bitBuf = 0
        var bitCount = 0

        fun emit(code: Int, bits: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += bits
            while (bitCount >= 8) {
                out.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        val table = HashMap<Int, Int>(4096)
        emit(clearCode, codeSize)

        if (data.isNotEmpty()) {
            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val k = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or k
                val existing = table[key]
                if (existing != null) {
                    prefix = existing
                } else {
                    emit(prefix, codeSize)
                    if (nextCode < maxTableSize) {
                        table[key] = nextCode++
                        if (nextCode > (1 shl codeSize) && codeSize < 12) {
                            codeSize++
                        }
                    } else {
                        emit(clearCode, codeSize)
                        table.clear()
                        codeSize = minCodeSize + 1
                        nextCode = eoiCode + 1
                    }
                    prefix = k
                }
            }
            emit(prefix, codeSize)
        }

        emit(eoiCode, codeSize)
        if (bitCount > 0) {
            out.write(bitBuf and 0xFF)
        }
        return out.toByteArray()
    }
}
