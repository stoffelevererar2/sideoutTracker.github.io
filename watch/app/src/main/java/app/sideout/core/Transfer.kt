package app.sideout.core

/**
 * Packs a finished match into texts short enough for QR codes, so the phone
 * can read it off the watch's screen. The phone reads the same format in
 * `transfer.js` at the repository root, where the layout is written out; a
 * change to one has to be made in the other.
 */
object Transfer {
    const val PREFIX = "SO1:"
    const val FORMAT = 1

    /**
     * The most bytes of a match in one part. With the prefix and the part
     * header this fills a QR code of version 5 (37 squares a side).
     */
    const val MAX_CHUNK = 96
    private const val MAX_PARTS = 64

    /** The order is part of the format: a rally stores the index. */
    val HOW_CODES: List<How> = listOf(
        How.UNKNOWN,
        How.ACE, How.BLOCK, How.DEFENSE, How.THEIR_ERROR,
        How.THEIR_KILL, How.SERVE_ERROR, How.TRANSITION_ERROR,
        How.KILL, How.THEIR_SERVE_ERROR, How.RALLY_WIN,
        How.ACED, How.BLOCKED, How.ATTACK_ERROR, How.THEIR_DEFENSE,
    )

    private const val B45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:"

    /** Base45 as in RFC 9285: two bytes become three characters. */
    fun base45(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 3 / 2 + 2)
        var i = 0
        while (i < bytes.size) {
            val a = bytes[i].toInt() and 0xFF
            if (i + 1 < bytes.size) {
                val n = a * 256 + (bytes[i + 1].toInt() and 0xFF)
                out.append(B45[n % 45]).append(B45[n / 45 % 45]).append(B45[n / 2025])
            } else {
                out.append(B45[a % 45]).append(B45[a / 45])
            }
            i += 2
        }
        return out.toString()
    }

    /** CRC-16/CCITT-FALSE. */
    fun crc16(bytes: ByteArray): Int {
        var crc = 0xFFFF
        for (b in bytes) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    /** The match as bytes. */
    fun pack(m: MatchRecord): ByteArray {
        val out = ArrayList<Int>(16 + m.events.size * 2)
        val startedAt = m.startedAt.coerceAtLeast(0L)
        val finishedAt = m.finishedAt
        out += FORMAT
        out += (if (m.askReceiver) 1 else 0) or (if (finishedAt != null) 2 else 0)
        for (i in 5 downTo 0) out += ((startedAt ushr (8 * i)) and 0xFF).toInt()
        val r = m.rules
        out += listOf(r.bestOf, r.setPoints, r.deciderPoints, r.switchEvery, r.deciderSwitchEvery).map { it.coerceIn(0, 255) }
        if (finishedAt != null) varint(out, seconds(finishedAt - startedAt))

        var lastSec = 0L
        for (e in m.events) {
            when (e) {
                is EndSet -> out += 0x00
                is SwapOurServer -> out += 0x01
                is SetStart -> out += 0x10 or (if (e.firstServe == Team.THEM) 2 else 0) or (if (e.ourFirstServer == 1) 1 else 0)
                is Rally -> {
                    val how = HOW_CODES.indexOf(e.how).coerceAtLeast(0)
                    val rcv = when (e.receiver) {
                        0 -> 1
                        1 -> 2
                        else -> 0
                    }
                    out += 0x80 or (if (e.winner == Team.THEM) 0x40 else 0) or (rcv shl 4) or how
                    val sec = maxOf(lastSec, seconds(e.endedAt - startedAt))
                    varint(out, sec - lastSec)
                    lastSec = sec
                }
            }
        }
        return ByteArray(out.size) { out[it].toByte() }
    }

    /** Cuts packed bytes into the texts of the QR codes, parts as equal as possible. */
    fun parts(bytes: ByteArray, maxChunk: Int = MAX_CHUNK): List<String> {
        val size = maxChunk.coerceAtLeast(1)
        val count = ((bytes.size + size - 1) / size).coerceAtLeast(1)
        require(count <= MAX_PARTS) { "too many parts" }
        val each = (bytes.size + count - 1) / count
        val crc = crc16(bytes)
        return (0 until count).map { i ->
            val chunk = bytes.copyOfRange(minOf(bytes.size, i * each), minOf(bytes.size, (i + 1) * each))
            PREFIX + base45(byteArrayOf((crc ushr 8).toByte(), crc.toByte(), i.toByte(), count.toByte()) + chunk)
        }
    }

    /** Milliseconds to whole seconds, halves rounded up, the way the phone does it. */
    private fun seconds(ms: Long): Long = Math.floorDiv(ms + 500, 1000L)

    private fun varint(out: MutableList<Int>, n: Long) {
        var v = n.coerceAtLeast(0L)
        while (v >= 0x80) {
            out += ((v and 0x7F) or 0x80).toInt()
            v = v ushr 7
        }
        out += v.toInt()
    }
}
