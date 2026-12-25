package app.sideout.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodecTest {

    private val events = listOf(
        SetStart(Team.THEM, 1),
        Rally(Team.US, How.KILL, endedAt = 1_000L),
        Rally(Team.THEM, How.THEIR_KILL, endedAt = 31_000L, startedAt = 20_000L),
        SwapOurServer,
        Rally(Team.US, How.UNKNOWN, endedAt = 60_000L),
        EndSet,
    )

    @Test
    fun aMatchSurvivesBeingWrittenAndReadBack() {
        val match = MatchRecord(
            id = "abc-123",
            startedAt = 500L,
            finishedAt = 90_000L,
            rules = Rules(bestOf = 1, setPoints = 15, switchEvery = 5),
            events = events,
        )
        val back = Codec.fromJson(JSONObject(Codec.toJson(match).toString()))
        assertEquals(match, back)
    }

    @Test
    fun aMatchInProgressHasNoFinishTime() {
        val match = MatchRecord(id = "x", startedAt = 1L, events = events.take(2))
        val back = Codec.fromJson(JSONObject(Codec.toJson(match).toString()))
        assertNull(back?.finishedAt)
        assertEquals(match, back)
    }

    @Test
    fun readsAMatchWrittenByThePhoneApp() {
        val phone = """
            {"v":1,"id":"m1","startedAt":1000,"finishedAt":null,"source":"phone",
             "names":{"me":"Anna","partner":"Bo"},
             "rules":{"bestOf":3,"setPoints":21,"deciderPoints":15,"switchEvery":7,"deciderSwitchEvery":5},
             "events":[{"t":"set","first":"us","server":0},
                       {"t":"rally","w":"us","how":"ACE","at":2000,"start":null},
                       {"t":"rally","w":"them","how":"THEIR_KILL","at":3000},
                       {"t":"swap"},{"t":"end"}]}
        """.trimIndent()
        val m = Codec.fromJson(JSONObject(phone))!!
        assertEquals(Rules(), m.rules)
        assertEquals(
            listOf(
                SetStart(Team.US, 0),
                Rally(Team.US, How.ACE, 2000L),
                Rally(Team.THEM, How.THEIR_KILL, 3000L),
                SwapOurServer,
                EndSet,
            ),
            m.events,
        )
        val s = m.state()
        assertEquals(1, s.sets.size)
        assertEquals(1, s.sets[0].us)
        assertEquals(1, s.sets[0].them)
    }

    @Test
    fun writesTheSameFieldNamesThePhoneAppReads() {
        val o = Codec.toJson(MatchRecord(id = "x", startedAt = 1L, events = events))
        assertEquals("watch", o.getString("source"))
        val rally = o.getJSONArray("events").getJSONObject(2)
        assertEquals("rally", rally.getString("t"))
        assertEquals("them", rally.getString("w"))
        assertEquals("THEIR_KILL", rally.getString("how"))
        assertEquals(31_000L, rally.getLong("at"))
        assertEquals(20_000L, rally.getLong("start"))
        val set = o.getJSONArray("events").getJSONObject(0)
        assertEquals("them", set.getString("first"))
        assertEquals(1, set.getInt("server"))
    }

    @Test
    fun thingsItDoesNotKnowAreSkippedNotFatal() {
        val odd = """
            {"id":"m2","startedAt":5,
             "rules":{"bestOf":7,"setPoints":900},
             "events":[{"t":"set","first":"us","server":0},
                       {"t":"timeout"},
                       {"t":"rally","w":"us","how":"SMASH","at":10},
                       "junk"]}
        """.trimIndent()
        val m = Codec.fromJson(JSONObject(odd))!!
        assertEquals(listOf(SetStart(Team.US, 0), Rally(Team.US, How.UNKNOWN, 10L)), m.events)
        assertEquals(3, m.rules.bestOf)
        assertEquals(50, m.rules.setPoints)
        assertNull(Codec.fromJson(JSONObject("""{"id":"no-events"}""")))
        assertNull(Codec.fromJson(JSONObject("""{"events":[]}""")))
    }
}
