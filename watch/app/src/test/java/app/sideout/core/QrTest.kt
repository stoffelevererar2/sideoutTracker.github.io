package app.sideout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class QrTest {

    private fun rows(q: QrCode): List<String> =
        (0 until q.size).map { y -> (0 until q.size).joinToString("") { x -> if (q.dark(x, y)) "#" else "." } }

    private fun digest(q: QrCode): String =
        MessageDigest.getInstance("SHA-256").digest(rows(q).joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }.take(16)

    /** Text of [length] characters that uses the whole alphabet. */
    private fun sampleText(length: Int, seed: Int): String {
        val chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:"
        var x = seed * 7919 + 17
        return buildString {
            repeat(length) {
                x = (x * 1103515245 + 12345) and 0x7FFFFFFF
                append(chars[(x ushr 8) % chars.length])
            }
        }
    }

    @Test
    fun capacitiesMatchTheStandard() {
        // Characters a code holds at the lowest error correction level, from the QR standard's table.
        val expected = listOf(25, 47, 77, 114, 154, 195, 224, 279, 335, 395, 468, 535, 619, 667, 758, 854, 938, 1046, 1153, 1249)
        assertEquals(expected, (1..20).map { Qr.capacity(it) })
        assertEquals(1, Qr.versionFor(25))
        assertEquals(2, Qr.versionFor(26))
        assertEquals(6, Qr.versionFor(195))
        assertEquals(7, Qr.versionFor(196))
        assertNull(Qr.versionFor(1250))
    }

    @Test
    fun theSizeFollowsTheVersion() {
        for (v in 1..Qr.MAX_VERSION) {
            val q = Qr.encode(sampleText(Qr.capacity(v), v))
            assertEquals(v, q.version)
            assertEquals(17 + 4 * v, q.size)
        }
    }

    @Test
    fun theThreeFinderPatternsAndTheTimingLinesAreInPlace() {
        val finder = listOf("#######", "#.....#", "#.###.#", "#.###.#", "#.###.#", "#.....#", "#######")
        for (v in listOf(1, 2, 6, 7, 13, 20)) {
            val q = Qr.encode(sampleText(Qr.capacity(v) - 3, v))
            val r = rows(q)
            val n = q.size
            assertEquals(finder, r.take(7).map { it.take(7) })
            assertEquals(finder, r.take(7).map { it.takeLast(7) })
            assertEquals(finder, r.takeLast(7).map { it.take(7) })
            // White separators around them.
            assertEquals("........", r[7].take(8))
            assertEquals("........", r[7].takeLast(8))
            assertEquals("........", r[n - 8].take(8))
            // The bottom right corner has no finder pattern.
            assertFalse(finder == r.takeLast(7).map { it.takeLast(7) })
            // Timing lines alternate between the finder patterns.
            for (i in 8 until n - 8) {
                assertEquals(i % 2 == 0, q.dark(i, 6))
                assertEquals(i % 2 == 0, q.dark(6, i))
            }
            // The one square that is always black.
            assertTrue(q.dark(8, n - 8))
        }
    }

    @Test
    fun onlyTheCompactAlphabetIsAccepted() {
        assertThrows(IllegalArgumentException::class.java) { Qr.encode("lower case") }
        assertThrows(IllegalArgumentException::class.java) { Qr.encode("A".repeat(Qr.capacity(Qr.MAX_VERSION) + 1)) }
        assertEquals(1, Qr.encode("").version)
    }

    /**
     * These codes were read back with two independent QR readers (OpenCV and
     * jsQR) when the generator was written. The fingerprints keep a later
     * change from quietly producing codes that no longer read.
     */
    @Test
    fun codesThatWereReadBackHaveNotChanged() {
        for ((key, want) in GOLDEN) {
            val (v, seed) = key
            assertEquals("version $v", want, digest(Qr.encode(sampleText(Qr.capacity(v) - seed, seed))))
        }
    }

    /** Writes codes out for checking with outside readers: set SIDEOUT_QR_DUMP to a folder. */
    @Test
    fun writeCodesForOutsideReaders() {
        val dir = System.getenv("SIDEOUT_QR_DUMP") ?: return
        File(dir).mkdirs()
        for (v in 1..Qr.MAX_VERSION) {
            for (seed in 0..2) {
                val text = sampleText(Qr.capacity(v) - seed, seed)
                val q = Qr.encode(text)
                File(dir, "v%02d-%d.txt".format(v, seed)).writeText(digest(q) + "\n" + text + "\n" + rows(q).joinToString("\n") + "\n")
            }
        }
    }

    private companion object {
        /** (version, seed) to fingerprint. */
        val GOLDEN: Map<Pair<Int, Int>, String> = mapOf(
            (1 to 0) to "130e17b3d02e92b8",
            (2 to 1) to "e689c55987ecf160",
            (3 to 0) to "ff5daa9d65d9bbd5",
            (4 to 2) to "f850d000d3ae801a",
            (5 to 1) to "16de10f07cb6d767",
            (6 to 0) to "18b7ad98b35aea5b",
            (6 to 2) to "9ee7190ab4951111",
            (7 to 1) to "f4c7a9340a55ca3b",
            (10 to 0) to "3c03ddd4934d08ac",
            (14 to 2) to "3a83ef219e178b3b",
            (20 to 1) to "e45d1c11bef9d885",
        )
    }
}
