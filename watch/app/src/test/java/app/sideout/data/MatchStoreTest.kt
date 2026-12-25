package app.sideout.data

import app.sideout.core.How
import app.sideout.core.Phase
import app.sideout.core.Rally
import app.sideout.core.Rules
import app.sideout.core.SetStart
import app.sideout.core.SwapOurServer
import app.sideout.core.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MatchStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var clock = 1_000L
    private fun store() = MatchStore(tmp.root) { clock }

    @Test
    fun aMatchInProgressIsStillThereAfterARestart() {
        val first = store()
        first.start(Rules(bestOf = 1))
        first.add(SetStart(Team.US, 1))
        first.add(Rally(Team.US, How.ACE, 2_000L))

        val again = store()
        assertEquals(first.current, again.current)
        assertEquals(1, again.current!!.state().us)
        assertEquals(1, again.current!!.rules.bestOf)
    }

    @Test
    fun undoTakesBackOneEntryAtATime() {
        val s = store()
        s.start(Rules())
        s.add(SetStart(Team.US, 0))
        s.add(Rally(Team.US))
        s.add(Rally(Team.THEM))
        s.undo()
        assertEquals(1, s.current!!.state().us)
        assertEquals(0, s.current!!.state().them)
        s.undo()
        s.undo()
        s.undo() // nothing left: must not fail
        assertTrue(s.current!!.events.isEmpty())
        assertEquals(0, store().current!!.events.size)
    }

    @Test
    fun finishingClosesTheOpenSetAndFilesTheMatch() {
        val s = store()
        s.start(Rules())
        s.add(SetStart(Team.US, 0))
        s.add(Rally(Team.US))
        s.add(Rally(Team.US))
        clock = 9_000L
        val saved = s.finish()

        assertNotNull(saved)
        assertNull(s.current)
        assertEquals(9_000L, saved!!.finishedAt)
        val state = saved.state()
        assertEquals(Phase.BETWEEN_SETS, state.phase)
        assertEquals(1, state.sets.size)
        assertEquals(2, state.sets[0].us)

        val again = store()
        assertNull(again.current)
        assertEquals(listOf(saved), again.history)
    }

    @Test
    fun aSetThatWasStartedButNeverPlayedIsLeftOut() {
        val s = store()
        s.start(Rules())
        s.add(SetStart(Team.US, 0))
        repeat(21) { s.add(Rally(Team.US)) }
        s.add(SetStart(Team.THEM, 1))
        s.add(SwapOurServer)
        val saved = s.finish()!!
        assertEquals(1, saved.state().sets.size)
        assertEquals(22, saved.events.size)
    }

    @Test
    fun aMatchWithNoRalliesIsNotSaved() {
        val s = store()
        s.start(Rules())
        s.add(SetStart(Team.US, 0))
        assertNull(s.finish())
        assertNull(s.current)
        assertTrue(s.history.isEmpty())
        assertTrue(store().history.isEmpty())
    }

    @Test
    fun newestMatchComesFirstAndDeleteRemovesOne() {
        val s = store()
        val ids = (1..3).map {
            s.start(Rules())
            s.add(SetStart(Team.US, 0))
            s.add(Rally(Team.US))
            s.finish()!!.id
        }
        assertEquals(ids.reversed(), s.history.map { it.id })
        s.delete(ids[1])
        assertEquals(listOf(ids[2], ids[0]), store().history.map { it.id })
    }

    @Test
    fun aDamagedFileDoesNotStopTheAppFromStarting() {
        File(tmp.root, "current.json").writeText("{ not json")
        File(tmp.root, "matches.json").writeText("[{\"id\":\"ok\",\"startedAt\":1,\"events\":[]}, 7, {\"broken\":true}]")
        val s = store()
        assertNull(s.current)
        assertEquals(listOf("ok"), s.history.map { it.id })
    }

    @Test
    fun theWhoReceivedSwitchIsKeptWithTheMatch() {
        val s = store()
        s.start(Rules(), askReceiver = true)
        s.add(SetStart(Team.THEM, 0))
        s.add(Rally(Team.US, How.KILL, 2_000L, receiver = 1))
        assertTrue(store().current!!.askReceiver)
        assertEquals(1, store().current!!.state().rallies[0].receiver)

        s.setAskReceiver(false)
        assertEquals(false, store().current!!.askReceiver)
        // Turning it off keeps what was already entered.
        assertEquals(1, store().current!!.state().rallies[0].receiver)
    }

    @Test
    fun discardDropsTheCurrentMatch() {
        val s = store()
        s.start(Rules())
        s.add(SetStart(Team.US, 0))
        s.discard()
        assertNull(s.current)
        assertNull(store().current)
    }
}
