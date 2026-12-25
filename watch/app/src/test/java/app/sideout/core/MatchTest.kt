package app.sideout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchTest {
    private val match = Match()

    private fun us(how: How = How.UNKNOWN, at: Long = 0L) = Rally(Team.US, how, at)
    private fun them(how: How = How.UNKNOWN, at: Long = 0L) = Rally(Team.THEM, how, at)
    private fun play(events: List<Event>) = match.replay(events)
    private fun points(winner: Team, n: Int): List<Event> = List(n) { Rally(winner) }

    @Test
    fun weKeepTheSameServerWhileWeKeepWinning() {
        val s = play(listOf(SetStart(Team.US, 0), us(), us()))
        assertEquals(Team.US, s.serving)
        assertEquals(0, s.ourServer)
        assertEquals(2, s.us)
    }

    @Test
    fun ourServerAlternatesEachTimeWeWinTheServeBack() {
        val start = listOf(SetStart(Team.US, 0), us(), them())
        assertEquals(Team.THEM, play(start).serving)

        val regained = play(start + us())
        assertEquals(Team.US, regained.serving)
        assertEquals(1, regained.ourServer)

        val regainedAgain = play(start + us() + them() + us())
        assertEquals(0, regainedAgain.ourServer)
    }

    @Test
    fun chosenFirstServerStartsWhenTheyServeFirst() {
        val s = play(listOf(SetStart(Team.THEM, 1), them(), us()))
        assertEquals(Team.US, s.serving)
        assertEquals(1, s.ourServer)
        assertEquals(1, s.rallies.size - 1)
        assertNull(s.rallies[0].server)
    }

    @Test
    fun setNeedsTwoPointLead() {
        val at20all = listOf(SetStart(Team.US)) + points(Team.THEM, 20) + points(Team.US, 20)
        assertEquals(Phase.PLAYING, play(at20all + us()).phase)

        val won = play(at20all + us() + us())
        assertEquals(Phase.BETWEEN_SETS, won.phase)
        assertEquals(1, won.setsUs)
        assertEquals(SetScore(1, 22, 20, Team.US), won.sets.single())
    }

    @Test
    fun ralliesAfterASetEndsAreIgnoredUntilTheNextSetStarts() {
        val s = play(listOf(SetStart(Team.US)) + points(Team.US, 21) + us())
        assertEquals(21, s.us)
        assertEquals(21, s.rallies.size)
    }

    @Test
    fun deciderIsPlayedToFifteenAndEndsTheMatch() {
        val twoSets = listOf(SetStart(Team.US)) + points(Team.US, 21) +
            SetStart(Team.THEM) + points(Team.THEM, 21) + SetStart(Team.US)
        assertEquals(15, match.targetFor(3))
        assertEquals(Phase.PLAYING, play(twoSets + points(Team.US, 14)).phase)

        val done = play(twoSets + points(Team.US, 15))
        assertEquals(Phase.MATCH_OVER, done.phase)
        assertEquals(2, done.setsUs)
        assertEquals(1, done.setsThem)
    }

    @Test
    fun matchEndsAfterTwoStraightSets() {
        val s = play(
            listOf(SetStart(Team.US)) + points(Team.US, 21) +
                SetStart(Team.THEM) + points(Team.US, 21),
        )
        assertEquals(Phase.MATCH_OVER, s.phase)
    }

    @Test
    fun sideSwitchEverySevenPointsAndEveryFiveInTheDecider() {
        val six = listOf(SetStart(Team.US)) + points(Team.US, 3) + points(Team.THEM, 3)
        assertFalse(play(six).switchSides)
        assertTrue(play(six + us()).switchSides)
        assertFalse(play(six + us() + us()).switchSides)

        val decider = listOf(SetStart(Team.US)) + points(Team.US, 21) +
            SetStart(Team.THEM) + points(Team.THEM, 21) + SetStart(Team.US)
        assertTrue(play(decider + points(Team.US, 5)).switchSides)
        assertFalse(play(decider + points(Team.US, 7)).switchSides)
    }

    @Test
    fun undoIsDroppingTheLastEvent() {
        val events = listOf(SetStart(Team.US, 0), us(), them(), us())
        val undone = play(events.dropLast(1))
        assertEquals(1, undone.us)
        assertEquals(1, undone.them)
        assertEquals(Team.THEM, undone.serving)
        assertEquals(0, undone.ourServer)
    }

    @Test
    fun swapCorrectsOurServer() {
        val s = play(listOf(SetStart(Team.US, 0), SwapOurServer, us(How.ACE)))
        assertEquals(1, s.rallies.single().server)
    }

    @Test
    fun endSetClosesAtTheCurrentScore() {
        val s = play(listOf(SetStart(Team.US)) + points(Team.US, 8) + points(Team.THEM, 5) + EndSet)
        assertEquals(Phase.BETWEEN_SETS, s.phase)
        assertEquals(SetScore(1, 8, 5, Team.US), s.sets.single())
    }

    @Test
    fun reasonThatDoesNotFitTheSituationIsDropped() {
        val s = play(listOf(SetStart(Team.US), us(How.ACED)))
        assertEquals(How.UNKNOWN, s.rallies.single().how)
    }

    @Test
    fun optionsDependOnWhoServedAndWhoWon() {
        assertEquals(
            listOf(How.ACE, How.BLOCK, How.DEFENSE, How.THEIR_ERROR),
            How.optionsFor(Team.US, Team.US),
        )
        assertEquals(How.KILL, How.optionsFor(Team.THEM, Team.US).first())
        assertEquals(3, How.optionsFor(Team.US, Team.THEM).size)
        assertEquals(4, How.optionsFor(Team.THEM, Team.THEM).size)
    }

    @Test
    fun statsAnswerTheSideoutAndBreakPointQuestions() {
        val s = play(
            listOf(
                SetStart(Team.US, 0),
                us(How.ACE, 10_000),               // I serve, we win
                them(How.SERVE_ERROR, 30_000),     // I serve, we lose
                us(How.KILL, 50_000),              // they serve, we side out
                us(How.BLOCK, 70_000),             // partner serves, we win
                them(How.THEIR_KILL, 90_000),      // partner serves, we lose
                them(How.ACED, 110_000),           // they serve, we lose
                us(How.THEIR_SERVE_ERROR, 130_000), // they serve, free point
            ),
        )
        val st = computeStats(s.rallies)

        assertEquals(7, st.rallies)
        assertEquals(3, st.receives)
        assertEquals(2, st.receivesWon)
        assertEquals(67, st.sideoutPct)
        assertEquals(50, st.firstBallPct)

        assertEquals(4, st.serves)
        assertEquals(2, st.servesWon)
        assertEquals(50, st.breakPct)
        assertEquals(1, st.count(How.ACE))
        assertEquals(1, st.count(How.BLOCK))
        assertEquals(0, st.count(How.DEFENSE))

        assertEquals(ServerStats(serves = 2, won = 1, aces = 1, errors = 1), st.servers[0])
        assertEquals(ServerStats(serves = 2, won = 1, aces = 0, errors = 0), st.servers[1])

        assertEquals(2, st.bestRunUs)
        assertEquals(2, st.bestRunThem)
        assertEquals(20, st.avgCycleSec)
    }

    @Test
    fun statsCanBeLimitedToOneSet() {
        val s = play(
            listOf(SetStart(Team.US)) + points(Team.US, 21) + SetStart(Team.THEM) + them() + us(),
        )
        val set2 = computeStats(s.rallies, set = 2)
        assertEquals(2, set2.rallies)
        assertEquals(2, set2.receives)
        assertEquals(50, set2.sideoutPct)
        assertNull(computeStats(emptyList()).sideoutPct)
    }

    @Test
    fun ralliesWithoutAReasonAreCountedPerSituation() {
        val s = play(
            listOf(
                SetStart(Team.US, 0),
                us(),            // we serve, we win, no reason
                us(How.ACE),
                them(),          // we serve, they win, no reason
                them(),          // they serve, they win, no reason
                them(How.ACED),
                us(),            // they serve, we win, no reason
            ),
        )
        val st = computeStats(s.rallies)
        assertEquals(4, st.unknownTotal)
        assertEquals(1, st.unknownFor(Team.US, Team.US))
        assertEquals(1, st.unknownFor(Team.US, Team.THEM))
        assertEquals(1, st.unknownFor(Team.THEM, Team.THEM))
        assertEquals(1, st.unknownFor(Team.THEM, Team.US))
    }

    @Test
    fun longRalliesAndPlayedTimeAreDerived() {
        val s = play(
            listOf(
                SetStart(Team.US, 0),
                us(How.DEFENSE, 10_000),            // we serve, long rally won
                them(How.TRANSITION_ERROR, 40_000), // we serve, long rally lost
                us(How.RALLY_WIN, 70_000),          // they serve, long rally won
                us(How.ACE, 100_000),
            ),
        )
        val st = computeStats(s.rallies)
        assertEquals(2, st.longWon)
        assertEquals(1, st.longLost)
        assertEquals(1, st.inPlay)
        assertEquals(90, st.playedSec)
        assertEquals(30, st.avgCycleSec)
    }

    @Test
    fun everySetStartChoiceGivesTheRightServingTeamAndServiceOrder() {
        for (first in listOf(Team.US, Team.THEM)) {
            for (server in 0..1) {
                val other = 1 - server
                val begun = play(listOf(SetStart(first, server)))
                assertEquals(Phase.PLAYING, begun.phase)
                assertEquals(first, begun.serving)
                assertEquals(server, begun.ourServer)

                // The first time the serve is ours, the chosen player serves.
                val ours: List<Event> =
                    if (first == Team.US) listOf(SetStart(first, server)) else listOf(SetStart(first, server), us())
                assertEquals(Team.US, play(ours).serving)
                assertEquals(server, play(ours).ourServer)
                // After that we take turns each time we win the serve back.
                assertEquals(other, play(ours + them() + us()).ourServer)
                assertEquals(server, play(ours + them() + us() + them() + us()).ourServer)
            }
        }
    }

    @Test
    fun eachSetStartsWithItsOwnChoices() {
        val s = play(
            listOf(SetStart(Team.US, 0)) + points(Team.US, 21) + SetStart(Team.THEM, 1) + them() + us() + us(),
        )
        assertEquals(2, s.set)
        assertEquals(Team.US, s.serving)
        assertEquals(1, s.ourServer)
        val set2 = s.rallies.filter { it.set == 2 }
        assertEquals(listOf(Team.THEM, Team.THEM, Team.US), set2.map { it.serving })
        assertEquals(listOf(null, null, 1), set2.map { it.server })
    }
}
