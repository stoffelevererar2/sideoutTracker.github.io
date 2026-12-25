package app.sideout.core

import kotlin.math.roundToInt

/** Serving numbers for one of our two players. */
data class ServerStats(
    val serves: Int = 0,
    val won: Int = 0,
    val aces: Int = 0,
    val errors: Int = 0,
) {
    val breakPct: Int? get() = pct(won, serves)
}

/** Numbers for the serves one of our two players received. */
data class ReceiverStats(
    val receives: Int = 0,
    val won: Int = 0,
    val kills: Int = 0,
    val aced: Int = 0,
) {
    val sideoutPct: Int? get() = pct(won, receives)
}

/** Who served and who won the rally. Every [How] except UNKNOWN belongs to one. */
data class Situation(val serving: Team, val winner: Team)

data class Stats(
    val rallies: Int,
    /** Rallies where they served, and how many of those we won. */
    val receives: Int,
    val receivesWon: Int,
    /** Rallies where we served, and how many of those we won. */
    val serves: Int,
    val servesWon: Int,
    val how: Map<How, Int>,
    /** Rallies with no reason recorded, by situation. */
    val unknown: Map<Situation, Int>,
    val bestRunUs: Int,
    val bestRunThem: Int,
    /** Index 0 is me, 1 is my partner. */
    val servers: List<ServerStats>,
    /** Sideout per player: the serves each of us received, where that was recorded. */
    val receivers: List<ReceiverStats>,
    /** Average seconds from one rally ending to the next, break included. */
    val avgCycleSec: Int?,
    /** Seconds from the first rally of each set to its last, summed. */
    val playedSec: Int,
) {
    fun count(h: How): Int = how[h] ?: 0

    fun unknownFor(serving: Team, winner: Team): Int = unknown[Situation(serving, winner)] ?: 0

    val unknownTotal: Int get() = count(How.UNKNOWN)

    /** Their serves that have a receiver recorded. */
    val receiversKnown: Int get() = receivers.sumOf { it.receives }

    /** How often we win the rally when they serve. Their serve errors count. */
    val sideoutPct: Int? get() = pct(receivesWon, receives)

    /** How often we win the rally when we serve. */
    val breakPct: Int? get() = pct(servesWon, serves)

    /** Their serves that were in play. */
    val inPlay: Int get() = receives - count(How.THEIR_SERVE_ERROR)

    /** Sideouts on our first attack, out of their serves that were in play. */
    val firstBallPct: Int? get() = pct(count(How.KILL), inPlay)

    /** Endings that can only happen after the first attack was kept in play. */
    val longWon: Int get() = count(How.DEFENSE) + count(How.RALLY_WIN)
    val longLost: Int get() = count(How.THEIR_DEFENSE) + count(How.TRANSITION_ERROR)
}

fun pct(n: Int, of: Int): Int? = if (of <= 0) null else (n * 100.0 / of).roundToInt()

/** Stats for the whole match, or for one set when [set] is given. */
fun computeStats(all: List<PlayedRally>, set: Int? = null): Stats {
    val rs = if (set == null) all else all.filter { it.set == set }

    var bestUs = 0
    var bestThem = 0
    var run = 0
    var runTeam: Team? = null
    var runSet = -1
    var gapSum = 0L
    var gaps = 0
    var prev: PlayedRally? = null
    for (r in rs) {
        // A run does not carry over from one set to the next.
        if (r.winner != runTeam || r.set != runSet) run = 0
        run++
        runTeam = r.winner
        runSet = r.set
        if (r.winner == Team.US) bestUs = maxOf(bestUs, run) else bestThem = maxOf(bestThem, run)

        val p = prev
        if (p != null && p.set == r.set && p.endedAt > 0 && r.endedAt > p.endedAt) {
            gapSum += r.endedAt - p.endedAt
            gaps++
        }
        prev = r
    }

    val servers = (0..1).map { i ->
        val mine = rs.filter { it.server == i }
        ServerStats(
            serves = mine.size,
            won = mine.count { it.winner == Team.US },
            aces = mine.count { it.how == How.ACE },
            errors = mine.count { it.how == How.SERVE_ERROR },
        )
    }

    val receivers = (0..1).map { i ->
        val mine = rs.filter { it.receiver == i }
        ReceiverStats(
            receives = mine.size,
            won = mine.count { it.winner == Team.US },
            kills = mine.count { it.how == How.KILL },
            aced = mine.count { it.how == How.ACED },
        )
    }

    return Stats(
        rallies = rs.size,
        receives = rs.count { it.serving == Team.THEM },
        receivesWon = rs.count { it.serving == Team.THEM && it.winner == Team.US },
        serves = rs.count { it.serving == Team.US },
        servesWon = rs.count { it.serving == Team.US && it.winner == Team.US },
        how = rs.groupingBy { it.how }.eachCount(),
        unknown = rs.filter { it.how == How.UNKNOWN }
            .groupingBy { Situation(it.serving, it.winner) }.eachCount(),
        bestRunUs = bestUs,
        bestRunThem = bestThem,
        servers = servers,
        receivers = receivers,
        avgCycleSec = if (gaps == 0) null else (gapSum / gaps / 1000.0).roundToInt(),
        playedSec = (gapSum / 1000.0).roundToInt(),
    )
}
