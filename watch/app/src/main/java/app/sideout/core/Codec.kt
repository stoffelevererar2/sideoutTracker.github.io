package app.sideout.core

import org.json.JSONArray
import org.json.JSONObject

/** A match as it is stored: its rules and the list of events, nothing derived. */
data class MatchRecord(
    val id: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val rules: Rules = Rules(),
    val events: List<Event> = emptyList(),
    /** Whether the tracking screen asks who received when they serve. Can change mid-match. */
    val askReceiver: Boolean = false,
) {
    fun state(): MatchState = Match(rules).replay(events)
}

/**
 * Matches as JSON, in the same shape the phone app stores and imports, so a
 * match tracked on the watch can be read there unchanged.
 */
object Codec {

    fun toJson(m: MatchRecord): JSONObject = JSONObject()
        .put("v", 1)
        .put("id", m.id)
        .put("startedAt", m.startedAt)
        .put("finishedAt", m.finishedAt ?: JSONObject.NULL)
        .put("source", "watch")
        .put("askReceiver", m.askReceiver)
        .put(
            "rules",
            JSONObject()
                .put("bestOf", m.rules.bestOf)
                .put("setPoints", m.rules.setPoints)
                .put("deciderPoints", m.rules.deciderPoints)
                .put("switchEvery", m.rules.switchEvery)
                .put("deciderSwitchEvery", m.rules.deciderSwitchEvery),
        )
        .put("events", JSONArray().also { arr -> m.events.forEach { arr.put(eventToJson(it)) } })

    /** Returns null for anything that is not a usable match. Unknown events are skipped. */
    fun fromJson(o: JSONObject?): MatchRecord? {
        if (o == null) return null
        val events = o.optJSONArray("events") ?: return null
        val id = o.optString("id")
        if (id.isEmpty()) return null
        val r = o.optJSONObject("rules") ?: JSONObject()
        val d = Rules()
        return MatchRecord(
            id = id,
            startedAt = o.optLong("startedAt"),
            finishedAt = if (o.isNull("finishedAt")) null else o.optLong("finishedAt"),
            rules = Rules(
                bestOf = if (r.optInt("bestOf", d.bestOf) == 1) 1 else 3,
                setPoints = r.optInt("setPoints", d.setPoints).coerceIn(5, 50),
                deciderPoints = r.optInt("deciderPoints", d.deciderPoints).coerceIn(5, 50),
                switchEvery = r.optInt("switchEvery", d.switchEvery).coerceIn(1, 50),
                deciderSwitchEvery = r.optInt("deciderSwitchEvery", d.deciderSwitchEvery).coerceIn(1, 50),
            ),
            events = (0 until events.length()).mapNotNull { eventFromJson(events.optJSONObject(it)) },
            askReceiver = o.optBoolean("askReceiver", false),
        )
    }

    fun eventToJson(e: Event): JSONObject = when (e) {
        is SetStart -> JSONObject().put("t", "set").put("first", name(e.firstServe)).put("server", e.ourFirstServer)
        is Rally -> JSONObject().put("t", "rally").put("w", name(e.winner)).put("how", e.how.name).put("at", e.endedAt)
            .also { o -> e.startedAt?.let { o.put("start", it) } }
            .also { o -> e.receiver?.let { o.put("rcv", it) } }
        SwapOurServer -> JSONObject().put("t", "swap")
        EndSet -> JSONObject().put("t", "end")
    }

    fun eventFromJson(o: JSONObject?): Event? = when (o?.optString("t")) {
        "set" -> SetStart(
            firstServe = if (o.optString("first") == "them") Team.THEM else Team.US,
            ourFirstServer = if (o.optInt("server") == 1) 1 else 0,
        )
        "rally" -> Rally(
            winner = if (o.optString("w") == "them") Team.THEM else Team.US,
            how = How.entries.firstOrNull { it.name == o.optString("how") } ?: How.UNKNOWN,
            endedAt = o.optLong("at"),
            startedAt = if (o.has("start") && !o.isNull("start")) o.optLong("start") else null,
            receiver = if (o.has("rcv") && !o.isNull("rcv")) o.optInt("rcv", -1).takeIf { it == 0 || it == 1 } else null,
        )
        "swap" -> SwapOurServer
        "end" -> EndSet
        else -> null
    }

    private fun name(t: Team): String = if (t == Team.THEM) "them" else "us"
}
