package app.sideout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferTest {

    private val t0 = 1798200000000L

    // The same match, and the same expected texts, are in the phone's tests
    // (test/transfer.test.js). If one side changes the format, its test fails.
    private val sample = MatchRecord(
        id = "any",
        startedAt = t0,
        finishedAt = t0 + 1834499,
        rules = Rules(bestOf = 1, setPoints = 15, deciderPoints = 15, switchEvery = 5, deciderSwitchEvery = 5),
        askReceiver = true,
        events = listOf(
            SetStart(Team.THEM, 1),
            Rally(Team.US, How.KILL, endedAt = t0 + 12000, receiver = 1),
            Rally(Team.US, How.ACE, endedAt = t0 + 30400),
            Rally(Team.THEM, How.THEIR_KILL, endedAt = t0 + 51500),
            Rally(Team.THEM, How.ACED, endedAt = t0 + 250000, receiver = 0),
            SwapOurServer,
            Rally(Team.US, How.THEIR_SERVE_ERROR, endedAt = t0 + 262000, receiver = 0),
            Rally(Team.THEM, How.UNKNOWN, endedAt = t0 + 262000),
            EndSet,
        ),
    )

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test
    fun base45AndTheChecksumMatchTheirPublishedExamples() {
        assertEquals("BB8", Transfer.base45("AB".toByteArray()))
        assertEquals("%69 VD92EX0", Transfer.base45("Hello!!".toByteArray()))
        assertEquals("UJCLQE7W581", Transfer.base45("base-45".toByteArray()))
        assertEquals(0x29B1, Transfer.crc16("123456789".toByteArray()))
    }

    @Test
    fun everyReasonForARallyHasAPlaceInTheFormat() {
        assertEquals(How.values().toSet(), Transfer.HOW_CODES.toSet())
        assertEquals(How.values().size, Transfer.HOW_CODES.size)
        assertEquals(How.UNKNOWN, Transfer.HOW_CODES[0])
        // The phone's list, name for name and in the same order.
        assertEquals(
            "UNKNOWN ACE BLOCK DEFENSE THEIR_ERROR THEIR_KILL SERVE_ERROR TRANSITION_ERROR " +
                "KILL THEIR_SERVE_ERROR RALLY_WIN ACED BLOCKED ATTACK_ERROR THEIR_DEFENSE",
            Transfer.HOW_CODES.joinToString(" ") { it.name },
        )
    }

    @Test
    fun aMatchPacksToTheAgreedBytesAndTexts() {
        val bytes = Transfer.pack(sample)
        assertEquals("010301a2ad127e00010f0f0505aa0e13a80c8112c516dbc60101990cc00000", hex(bytes))
        assertEquals(listOf("SO1:O7P100Y50D90Q*L -F160K+1AW03Z10BLCEG9-OCZRW50UFJCCO00"), Transfer.parts(bytes))
        assertEquals(
            listOf("SO1:O7P300Y50D90Q*L -F160F0", "SO1:O7PY50PS0JML\$L26Q1ZG2M0", "SO1:O7PKB0CZRW50UFJCCO00"),
            Transfer.parts(bytes, 12),
        )
    }

    @Test
    fun anUnfinishedMatchHasNoFinishTime() {
        val bytes = Transfer.pack(sample.copy(finishedAt = null, askReceiver = false))
        assertEquals(0, bytes[1].toInt())
        // One byte shorter: the two-byte finish time is gone, nothing else moved.
        assertEquals(Transfer.pack(sample).size - 2, bytes.size)
    }

    @Test
    fun aLongMatchIsCutIntoPartsThatFitASmallCode() {
        val events = ArrayList<Event>()
        events += SetStart(Team.US, 0)
        repeat(120) { i ->
            events += Rally(if (i % 2 == 0) Team.US else Team.THEM, How.UNKNOWN, endedAt = t0 + i * 20_000L, receiver = if (i % 3 == 0) 1 else null)
        }
        val bytes = Transfer.pack(MatchRecord("x", t0, t0 + 3_000_000, events = events))
        // Two bytes a rally, plus the header, the finish time and the one set start.
        assertEquals(13 + 2 + 1 + 240, bytes.size)

        val parts = Transfer.parts(bytes)
        assertEquals(3, parts.size)
        for (p in parts) {
            assertTrue(p.startsWith(Transfer.PREFIX))
            assertTrue("a part must fit a version 5 code", p.length <= Qr.capacity(5))
        }
        assertTrue(parts.maxOf { it.length } - parts.minOf { it.length } <= 3)
        assertEquals(listOf(5, 5, 5), parts.map { Qr.versionFor(it.length) })
        // A match that fills a part to the brim still fits, with no room to spare.
        assertEquals(Qr.capacity(5), Transfer.parts(ByteArray(Transfer.MAX_CHUNK)).single().length)
        assertEquals(2, Transfer.parts(ByteArray(Transfer.MAX_CHUNK + 1)).size)
        // Smaller parts for bigger squares.
        assertTrue(Transfer.parts(bytes, 69).all { it.length <= Qr.capacity(4) })
        assertTrue(Transfer.parts(bytes, 44).all { it.length <= Qr.capacity(3) })
    }
}
