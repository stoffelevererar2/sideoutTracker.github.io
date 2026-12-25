package app.sideout.core

enum class Team { US, THEM }

/**
 * How a rally ended, seen from our side. Each value belongs to exactly one
 * situation (who served, who won), so a plain count per value is already a stat.
 * Within a situation the most common ending comes first: the UI gives it the
 * biggest button.
 */
enum class How(val serving: Team?, val winner: Team?, val label: String) {
    ACE(Team.US, Team.US, "Ace"),
    BLOCK(Team.US, Team.US, "Block"),
    DEFENSE(Team.US, Team.US, "Defense"),
    THEIR_ERROR(Team.US, Team.US, "Their error"),

    THEIR_KILL(Team.US, Team.THEM, "Their kill"),
    SERVE_ERROR(Team.US, Team.THEM, "Serve error"),
    TRANSITION_ERROR(Team.US, Team.THEM, "Our error"),

    KILL(Team.THEM, Team.US, "Kill"),
    THEIR_SERVE_ERROR(Team.THEM, Team.US, "Their serve error"),
    RALLY_WIN(Team.THEM, Team.US, "Rally win"),

    ACED(Team.THEM, Team.THEM, "Aced"),
    BLOCKED(Team.THEM, Team.THEM, "Blocked"),
    ATTACK_ERROR(Team.THEM, Team.THEM, "Our error"),
    THEIR_DEFENSE(Team.THEM, Team.THEM, "Their defense"),

    UNKNOWN(null, null, "Skip");

    companion object {
        fun optionsFor(serving: Team, winner: Team): List<How> =
            values().filter { it.serving == serving && it.winner == winner }
    }
}

/** Everything the user can do during a match. The match is the list of these. */
sealed interface Event

/** Starts a set. [ourFirstServer] is 0 for me, 1 for my partner. */
data class SetStart(val firstServe: Team, val ourFirstServer: Int = 0) : Event

/**
 * One finished rally. Times are epoch milliseconds; [startedAt] is optional.
 * [receiver] is optional too: which of us received their serve, 0 me, 1 partner.
 */
data class Rally(
    val winner: Team,
    val how: How = How.UNKNOWN,
    val endedAt: Long = 0L,
    val startedAt: Long? = null,
    val receiver: Int? = null,
) : Event

/** Corrects which of us is serving when the tracked order has drifted. */
data object SwapOurServer : Event

/** Ends the set at the current score, for games that are not played to the target. */
data object EndSet : Event

data class Rules(
    val bestOf: Int = 3,
    val setPoints: Int = 21,
    val deciderPoints: Int = 15,
    val switchEvery: Int = 7,
    val deciderSwitchEvery: Int = 5,
)

enum class Phase { BETWEEN_SETS, PLAYING, MATCH_OVER }

data class SetScore(val number: Int, val us: Int, val them: Int, val winner: Team?)

/** A rally with the context the stats need, filled in by the rules. */
data class PlayedRally(
    val set: Int,
    val serving: Team,
    /** Which of us served (0 me, 1 partner); null when they served. */
    val server: Int?,
    val winner: Team,
    val how: How,
    val usAfter: Int,
    val themAfter: Int,
    val endedAt: Long,
    val startedAt: Long?,
    /** Which of us received their serve (0 me, 1 partner); null when not recorded or not received. */
    val receiver: Int? = null,
)

data class MatchState(
    val phase: Phase = Phase.BETWEEN_SETS,
    val set: Int = 0,
    val us: Int = 0,
    val them: Int = 0,
    val setsUs: Int = 0,
    val setsThem: Int = 0,
    val serving: Team = Team.US,
    /** Who serves for us now, or next time we get the serve. */
    val ourServer: Int = 0,
    val weHaveServed: Boolean = false,
    /** True right after a rally that calls for a side switch. */
    val switchSides: Boolean = false,
    val sets: List<SetScore> = emptyList(),
    val rallies: List<PlayedRally> = emptyList(),
)

/**
 * Beach volleyball rules as a pure function of the event list. Undo is
 * "drop the last event and replay", so there is no separate undo logic to get wrong.
 */
class Match(val rules: Rules = Rules()) {

    fun replay(events: List<Event>): MatchState =
        events.fold(MatchState()) { state, event -> step(state, event) }

    fun step(s: MatchState, e: Event): MatchState = when (e) {
        is SetStart -> if (s.phase != Phase.BETWEEN_SETS) s else s.copy(
            phase = Phase.PLAYING,
            set = s.set + 1,
            us = 0,
            them = 0,
            serving = e.firstServe,
            ourServer = e.ourFirstServer,
            weHaveServed = e.firstServe == Team.US,
            switchSides = false,
        )
        is Rally -> if (s.phase != Phase.PLAYING) s else playRally(s, e)
        is SwapOurServer -> if (s.phase != Phase.PLAYING) s else s.copy(
            ourServer = 1 - s.ourServer,
            switchSides = false,
        )
        is EndSet -> if (s.phase != Phase.PLAYING) s else closeSet(s, leader(s))
    }

    fun targetFor(set: Int): Int = if (isDecider(set)) rules.deciderPoints else rules.setPoints

    private fun switchEveryFor(set: Int): Int =
        if (isDecider(set)) rules.deciderSwitchEvery else rules.switchEvery

    private fun isDecider(set: Int): Boolean = rules.bestOf > 1 && set == rules.bestOf

    private fun leader(s: MatchState): Team? = when {
        s.us > s.them -> Team.US
        s.them > s.us -> Team.THEM
        else -> null
    }

    private fun playRally(s: MatchState, r: Rally): MatchState {
        val us = s.us + if (r.winner == Team.US) 1 else 0
        val them = s.them + if (r.winner == Team.THEM) 1 else 0
        // A reason that does not fit who served and who won is dropped, not trusted.
        val how = if (r.how.serving == s.serving && r.how.winner == r.winner) r.how else How.UNKNOWN
        val played = PlayedRally(
            set = s.set,
            serving = s.serving,
            server = if (s.serving == Team.US) s.ourServer else null,
            winner = r.winner,
            how = how,
            usAfter = us,
            themAfter = them,
            endedAt = r.endedAt,
            startedAt = r.startedAt,
            // A serve that never came over was not received by anyone.
            receiver = r.receiver.takeIf {
                s.serving == Team.THEM && how != How.THEIR_SERVE_ERROR && (it == 0 || it == 1)
            },
        )
        // Our server alternates each time we win the serve back, but not the
        // first time we get it in a set: then the chosen first server starts.
        var ourServer = s.ourServer
        var weHaveServed = s.weHaveServed
        if (s.serving == Team.THEM && r.winner == Team.US) {
            if (weHaveServed) ourServer = 1 - ourServer
            weHaveServed = true
        }
        val next = s.copy(
            us = us,
            them = them,
            serving = r.winner,
            ourServer = ourServer,
            weHaveServed = weHaveServed,
            rallies = s.rallies + played,
        )
        val target = targetFor(s.set)
        return when {
            us >= target && us - them >= 2 -> closeSet(next, Team.US)
            them >= target && them - us >= 2 -> closeSet(next, Team.THEM)
            else -> next.copy(switchSides = (us + them) % switchEveryFor(s.set) == 0)
        }
    }

    private fun closeSet(s: MatchState, winner: Team?): MatchState {
        val setsUs = s.setsUs + if (winner == Team.US) 1 else 0
        val setsThem = s.setsThem + if (winner == Team.THEM) 1 else 0
        val needed = rules.bestOf / 2 + 1
        val over = setsUs >= needed || setsThem >= needed || s.set >= rules.bestOf
        return s.copy(
            phase = if (over) Phase.MATCH_OVER else Phase.BETWEEN_SETS,
            setsUs = setsUs,
            setsThem = setsThem,
            switchSides = false,
            sets = s.sets + SetScore(s.set, s.us, s.them, winner),
        )
    }
}
