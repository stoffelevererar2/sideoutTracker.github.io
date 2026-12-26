package app.sideout.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A QR code: [size] squares each way. */
class QrCode(val version: Int, val size: Int, private val modules: BooleanArray) {
    /** Whether the square in column [x], row [y] is black. */
    fun dark(x: Int, y: Int): Boolean = modules[y * size + x]
}

/**
 * Makes QR codes for text of digits, capital letters and the characters
 * " $%*+-./:" (the "alphanumeric" kind), with the lowest level of error
 * correction. That is all the match transfer needs, and it keeps the squares
 * as large as they can be on a small screen.
 */
object Qr {
    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:"
    const val MAX_VERSION = 20

    // Error correction level L, by version. Index 0 is not used.
    private val ECC_PER_BLOCK = intArrayOf(-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28)
    private val BLOCKS = intArrayOf(-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8)

    /** How many characters a code of this version holds. */
    fun capacity(version: Int): Int {
        val bits = dataCodewords(version) * 8 - 4 - countBits(version)
        return bits / 11 * 2 + (if (bits % 11 >= 6) 1 else 0)
    }

    /** The smallest version that holds [length] characters, or null when none does. */
    fun versionFor(length: Int): Int? = (1..MAX_VERSION).firstOrNull { capacity(it) >= length }

    fun encode(text: String): QrCode {
        require(text.all { it in CHARS }) { "only digits, capital letters and \" \$%*+-./:\" can be encoded" }
        val version = requireNotNull(versionFor(text.length)) { "too long for a QR code: ${text.length} characters" }
        val codewords = withErrorCorrection(dataBytes(text, version), version)
        return Builder(version).build(codewords)
    }

    private fun countBits(version: Int) = if (version <= 9) 9 else 11

    /** Squares that carry data or error correction, for a version. */
    private fun rawModules(version: Int): Int {
        var result = (16 * version + 128) * version + 64
        if (version >= 2) {
            val align = version / 7 + 2
            result -= (25 * align - 10) * align - 55
            if (version >= 7) result -= 36
        }
        return result
    }

    private fun dataCodewords(version: Int) = rawModules(version) / 8 - ECC_PER_BLOCK[version] * BLOCKS[version]

    private fun dataBytes(text: String, version: Int): IntArray {
        val bits = ArrayList<Boolean>()
        fun put(value: Int, length: Int) {
            for (i in length - 1 downTo 0) bits += (value ushr i) and 1 == 1
        }
        put(0b0010, 4)
        put(text.length, countBits(version))
        var i = 0
        while (i + 1 < text.length) {
            put(CHARS.indexOf(text[i]) * 45 + CHARS.indexOf(text[i + 1]), 11)
            i += 2
        }
        if (i < text.length) put(CHARS.indexOf(text[i]), 6)

        val capacity = dataCodewords(version) * 8
        put(0, min(4, capacity - bits.size))
        put(0, (8 - bits.size % 8) % 8)
        var pad = 0xEC
        while (bits.size < capacity) {
            put(pad, 8)
            pad = pad xor 0xEC xor 0x11
        }
        return IntArray(bits.size / 8) { b -> (0 until 8).fold(0) { acc, k -> (acc shl 1) or (if (bits[b * 8 + k]) 1 else 0) } }
    }

    /** Splits the data into blocks, adds each block's error correction, and interleaves them. */
    private fun withErrorCorrection(data: IntArray, version: Int): IntArray {
        val blocks = BLOCKS[version]
        val eccLen = ECC_PER_BLOCK[version]
        val raw = rawModules(version) / 8
        val shortBlocks = blocks - raw % blocks
        val shortLen = raw / blocks
        val divisor = rsDivisor(eccLen)

        val parts = ArrayList<IntArray>()
        var k = 0
        for (i in 0 until blocks) {
            val len = shortLen - eccLen + (if (i < shortBlocks) 0 else 1)
            val dat = data.copyOfRange(k, k + len)
            k += len
            val block = IntArray(shortLen + 1)
            dat.copyInto(block)
            rsRemainder(dat, divisor).copyInto(block, block.size - eccLen)
            parts += block
        }
        val result = ArrayList<Int>(raw)
        for (i in 0 until shortLen + 1) {
            for (j in 0 until blocks) {
                // A short block has no data byte in the last data column.
                if (i != shortLen - eccLen || j >= shortBlocks) result += parts[j][i]
            }
        }
        return result.toIntArray()
    }

    private fun rsDivisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in result.indices) {
                result[j] = gfMultiply(result[j], root)
                if (j + 1 < result.size) result[j] = result[j] xor result[j + 1]
            }
            root = gfMultiply(root, 2)
        }
        return result
    }

    private fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
        val result = IntArray(divisor.size)
        for (b in data) {
            val factor = b xor result[0]
            result.copyInto(result, 0, 1)
            result[result.size - 1] = 0
            for (i in result.indices) result[i] = result[i] xor gfMultiply(divisor[i], factor)
        }
        return result
    }

    /** Multiplication in the field QR codes use, GF(256) with polynomial 0x11D. */
    private fun gfMultiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    /** Lays the fixed patterns and the codewords out on the grid and picks the mask. */
    private class Builder(val version: Int) {
        val size = version * 4 + 17
        val modules = BooleanArray(size * size)
        val fixed = BooleanArray(size * size)

        fun build(codewords: IntArray): QrCode {
            drawFixedPatterns()
            drawCodewords(codewords)
            var best = 0
            var bestPenalty = Int.MAX_VALUE
            for (mask in 0 until 8) {
                applyMask(mask)
                drawFormat(mask)
                val p = penalty()
                if (p < bestPenalty) {
                    best = mask
                    bestPenalty = p
                }
                applyMask(mask) // applying it twice takes it off again
            }
            applyMask(best)
            drawFormat(best)
            return QrCode(version, size, modules)
        }

        private fun get(x: Int, y: Int) = modules[y * size + x]

        private fun setFixed(x: Int, y: Int, dark: Boolean) {
            modules[y * size + x] = dark
            fixed[y * size + x] = true
        }

        private fun drawFixedPatterns() {
            for (i in 0 until size) {
                setFixed(6, i, i % 2 == 0)
                setFixed(i, 6, i % 2 == 0)
            }
            drawFinder(3, 3)
            drawFinder(size - 4, 3)
            drawFinder(3, size - 4)

            val pos = alignmentPositions()
            for (i in pos.indices) {
                for (j in pos.indices) {
                    // The three corners with finder patterns have no alignment pattern.
                    val corner = (i == 0 && j == 0) || (i == 0 && j == pos.lastIndex) || (i == pos.lastIndex && j == 0)
                    if (!corner) drawAlignment(pos[i], pos[j])
                }
            }
            drawFormat(0) // reserves the squares; the real value comes with the mask
            drawVersion()
        }

        private fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) {
                        val ring = max(abs(dx), abs(dy))
                        setFixed(x, y, ring != 2 && ring != 4)
                    }
                }
            }
        }

        private fun drawAlignment(cx: Int, cy: Int) {
            for (dy in -2..2) {
                for (dx in -2..2) setFixed(cx + dx, cy + dy, max(abs(dx), abs(dy)) != 1)
            }
        }

        private fun alignmentPositions(): IntArray {
            if (version == 1) return IntArray(0)
            val count = version / 7 + 2
            val step = (version * 4 + count * 2 + 1) / (count * 2 - 2) * 2
            val result = IntArray(count)
            result[0] = 6
            var pos = size - 7
            for (i in count - 1 downTo 1) {
                result[i] = pos
                pos -= step
            }
            return result
        }

        /** Error correction level (L) and mask, written twice around the finder patterns. */
        private fun drawFormat(mask: Int) {
            val data = (1 shl 3) or mask // 1 is level L
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = (bits ushr i) and 1 == 1

            for (i in 0..5) setFixed(8, i, bit(i))
            setFixed(8, 7, bit(6))
            setFixed(8, 8, bit(7))
            setFixed(7, 8, bit(8))
            for (i in 9 until 15) setFixed(14 - i, 8, bit(i))

            for (i in 0 until 8) setFixed(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) setFixed(8, size - 15 + i, bit(i))
            setFixed(8, size - 8, true)
        }

        private fun drawVersion() {
            if (version < 7) return
            var rem = version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val dark = (bits ushr i) and 1 == 1
                val a = size - 11 + i % 3
                val b = i / 3
                setFixed(a, b, dark)
                setFixed(b, a, dark)
            }
        }

        /** Fills the free squares in the zigzag order of the standard, from the bottom right. */
        private fun drawCodewords(data: IntArray) {
            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    for (j in 0..1) {
                        val x = right - j
                        val upward = (right + 1) and 2 == 0
                        val y = if (upward) size - 1 - vert else vert
                        if (!fixed[y * size + x] && i < data.size * 8) {
                            modules[y * size + x] = (data[i ushr 3] ushr (7 - (i and 7))) and 1 == 1
                            i++
                        }
                    }
                }
                right -= 2
            }
        }

        private fun applyMask(mask: Int) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (fixed[y * size + x]) continue
                    val invert = when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (x / 3 + y / 2) % 2 == 0
                        5 -> x * y % 2 + x * y % 3 == 0
                        6 -> (x * y % 2 + x * y % 3) % 2 == 0
                        else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                    }
                    if (invert) modules[y * size + x] = !modules[y * size + x]
                }
            }
        }

        /** The standard's score for how hard a masked code is to read; lower is better. */
        private fun penalty(): Int {
            var result = 0
            // Runs of five or more squares of one colour, in rows and in columns.
            for (line in 0 until size) {
                for (rows in listOf(true, false)) {
                    var run = 0
                    var colour = false
                    for (k in 0 until size) {
                        val c = if (rows) get(k, line) else get(line, k)
                        if (k > 0 && c == colour) {
                            run++
                            if (run == 5) result += 3 else if (run > 5) result++
                        } else {
                            colour = c
                            run = 1
                        }
                    }
                }
            }
            // Two-by-two blocks of one colour.
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val c = get(x, y)
                    if (c == get(x + 1, y) && c == get(x, y + 1) && c == get(x + 1, y + 1)) result += 3
                }
            }
            // Anything that looks like a finder pattern with white beside it.
            val pattern = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
            for (line in 0 until size) {
                for (k in 0..size - 11) {
                    for (rows in listOf(true, false)) {
                        var forward = true
                        var backward = true
                        for (n in 0 until 11) {
                            val c = if (rows) get(k + n, line) else get(line, k + n)
                            if (c != pattern[n]) forward = false
                            if (c != pattern[10 - n]) backward = false
                        }
                        if (forward) result += 40
                        if (backward) result += 40
                    }
                }
            }
            // Far from half black, half white.
            val dark = modules.count { it }
            val total = size * size
            result += ((abs(dark * 20 - total * 10) + total - 1) / total - 1) * 10
            return result
        }
    }
}
