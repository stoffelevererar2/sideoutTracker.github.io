package app.sideout.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sideout.core.Codec
import app.sideout.core.EndSet
import app.sideout.core.Event
import app.sideout.core.MatchRecord
import app.sideout.core.Phase
import app.sideout.core.Rules
import app.sideout.core.SetStart
import app.sideout.core.SwapOurServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The match being tracked and the finished ones, kept on the watch.
 * Every change is written to disk at once, so nothing is lost if the app is
 * closed or the watch restarts mid-match.
 */
class MatchStore(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {

    var current: MatchRecord? by mutableStateOf(null)
        private set

    /** Finished matches, newest first. */
    var history: List<MatchRecord> by mutableStateOf(emptyList())
        private set

    private val currentFile = File(dir, "current.json")
    private val historyFile = File(dir, "matches.json")

    init {
        current = read(currentFile)?.let { runCatching { Codec.fromJson(JSONObject(it)) }.getOrNull() }
        history = read(historyFile)?.let { text ->
            runCatching {
                val arr = JSONArray(text)
                (0 until arr.length()).mapNotNull { Codec.fromJson(arr.optJSONObject(it)) }
            }.getOrNull()
        } ?: emptyList()
    }

    fun start(rules: Rules, askReceiver: Boolean = false) {
        current = MatchRecord(
            id = UUID.randomUUID().toString(),
            startedAt = now(),
            rules = rules,
            askReceiver = askReceiver,
        )
        saveCurrent()
    }

    /** Switches the "who received" question on or off for the match in progress. */
    fun setAskReceiver(on: Boolean) {
        val m = current ?: return
        current = m.copy(askReceiver = on)
        saveCurrent()
    }

    fun add(event: Event) {
        val m = current ?: return
        current = m.copy(events = m.events + event)
        saveCurrent()
    }

    /** Takes back the last thing that was entered. */
    fun undo() {
        val m = current ?: return
        if (m.events.isEmpty()) return
        current = m.copy(events = m.events.dropLast(1))
        saveCurrent()
    }

    fun discard() {
        current = null
        saveCurrent()
    }

    /**
     * Moves the current match to the finished ones and returns it. A match
     * with no rallies is dropped and null is returned.
     */
    fun finish(): MatchRecord? {
        var m = current ?: return null
        // A set that was started but never played is not part of the match.
        m = m.copy(events = m.events.dropLastWhile { it is SetStart || it is SwapOurServer })
        if (m.state().phase == Phase.PLAYING) m = m.copy(events = m.events + EndSet)
        current = null
        saveCurrent()
        if (m.state().rallies.isEmpty()) return null
        m = m.copy(finishedAt = now())
        history = (listOf(m) + history).take(MAX_HISTORY)
        saveHistory()
        return m
    }

    fun delete(id: String) {
        history = history.filterNot { it.id == id }
        saveHistory()
    }

    private fun saveCurrent() {
        val m = current
        if (m == null) currentFile.delete() else write(currentFile, Codec.toJson(m).toString())
    }

    private fun saveHistory() {
        val arr = JSONArray()
        history.forEach { arr.put(Codec.toJson(it)) }
        write(historyFile, arr.toString())
    }

    private fun read(f: File): String? = runCatching { if (f.exists()) f.readText() else null }.getOrNull()

    /** Writes to a side file first, so a crash mid-write cannot leave half a file. */
    private fun write(f: File, text: String) {
        try {
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (_: Exception) {
            // A failed write keeps the previous file; the match in memory is unaffected.
        }
    }

    private companion object {
        const val MAX_HISTORY = 50
    }
}
