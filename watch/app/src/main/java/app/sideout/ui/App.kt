package app.sideout.ui

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.MaterialTheme
import app.sideout.Buzzer
import app.sideout.core.EndSet
import app.sideout.core.How
import app.sideout.core.MatchRecord
import app.sideout.core.Phase
import app.sideout.core.Rally
import app.sideout.core.SetStart
import app.sideout.core.SwapOurServer
import app.sideout.core.Team
import app.sideout.data.MatchStore
import kotlinx.coroutines.delay

/** Taps this soon after the screen changed are ignored, so one touch cannot count twice. */
private const val GUARD_MS = 300L

private const val PREF_FORMAT = "format"

/** Which of us was chosen as first server last time: 0 is me, 1 is my partner. */
private const val PREF_FIRST_SERVER = "first_server"

/** Whether new matches ask who received when they serve. */
private const val PREF_ASK_RECEIVER = "ask_receiver"

@Composable
fun SideoutApp(store: MatchStore, buzzer: Buzzer, prefs: SharedPreferences) {
    MaterialTheme {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            var formatIndex by remember {
                mutableIntStateOf(prefs.getInt(PREF_FORMAT, 0).coerceIn(0, FORMATS.lastIndex))
            }
            var askReceiver by remember { mutableStateOf(prefs.getBoolean(PREF_ASK_RECEIVER, true)) }
            // The id of a finished match that is open, if any.
            var openId by remember { mutableStateOf<String?>(null) }
            val open = store.history.firstOrNull { it.id == openId }
            // Whether the open match is being shown as codes for the phone.
            var sending by remember(openId) { mutableStateOf(false) }
            val match = store.current

            when {
                match != null -> TrackFlow(
                    store, match, buzzer, prefs,
                    // The next match starts the way this one was left.
                    onAskReceiver = { askReceiver = it },
                    onSaved = { openId = it?.id },
                )
                open != null && sending -> SendScreen(open, onClose = { sending = false })
                open != null -> FinishedScreen(
                    match = open,
                    onClose = { openId = null },
                    onSend = { sending = true },
                    onDelete = {
                        store.delete(open.id)
                        openId = null
                    },
                )
                else -> HomeScreen(
                    history = store.history,
                    format = FORMATS[formatIndex],
                    onFormat = {
                        formatIndex = (formatIndex + 1) % FORMATS.size
                        prefs.edit().putInt(PREF_FORMAT, formatIndex).apply()
                    },
                    askReceiver = askReceiver,
                    onAskReceiver = {
                        askReceiver = !askReceiver
                        prefs.edit().putBoolean(PREF_ASK_RECEIVER, askReceiver).apply()
                    },
                    onStart = {
                        openId = null
                        store.start(FORMATS[formatIndex].rules, askReceiver)
                    },
                    onOpen = { openId = it.id },
                )
            }
        }
    }
}

private enum class Panel { NONE, MORE, STATS, UNDO }

/** The first tap of a rally: who won, and who received if that was asked. */
private data class Pending(val winner: Team, val receiver: Int?)

/** Everything between "Start match" and "Save match". */
@Composable
private fun TrackFlow(
    store: MatchStore,
    match: MatchRecord,
    buzzer: Buzzer,
    prefs: SharedPreferences,
    onAskReceiver: (Boolean) -> Unit,
    onSaved: (MatchRecord?) -> Unit,
) {
    val state = remember(match) { match.state() }
    // What the first tap said, while the reason is still being asked for.
    var pending by remember { mutableStateOf<Pending?>(null) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var guardUntil by remember { mutableLongStateOf(0L) }
    var undone by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }

    val guard = { guardUntil = SystemClock.uptimeMillis() + GUARD_MS }
    val guarded = { SystemClock.uptimeMillis() < guardUntil }

    KeepScreenOn(state.phase != Phase.MATCH_OVER)

    LaunchedEffect(undone) {
        if (undone > 0) {
            notice = "UNDONE"
            delay(1500)
            notice = null
        }
    }

    val commit = { first: Pending, how: How ->
        store.add(Rally(first.winner, how, endedAt = System.currentTimeMillis(), receiver = first.receiver))
        pending = null
        guard()
        val after = store.current?.state()
        when {
            after == null -> Unit
            after.phase != Phase.PLAYING -> buzzer.setOver()
            after.switchSides -> buzzer.switchSides()
            else -> buzzer.tick()
        }
    }
    val undo = {
        store.undo()
        pending = null
        panel = Panel.NONE
        undone++
        guard()
        buzzer.tick()
    }
    val finish = {
        panel = Panel.NONE
        pending = null
        onSaved(store.finish())
    }

    when {
        panel == Panel.UNDO -> UndoScreen(
            what = undoPrompt(match.events.lastOrNull(), state.rallies.lastOrNull()).first,
            action = undoPrompt(match.events.lastOrNull(), state.rallies.lastOrNull()).second,
            onUndo = undo,
            onClose = {
                panel = Panel.NONE
                guard()
            },
        )

        state.phase == Phase.MATCH_OVER -> {
            BackHandler { panel = Panel.UNDO }
            MatchOverScreen(state, onSave = finish, onUndo = undo)
        }

        state.phase == Phase.BETWEEN_SETS -> SetStartScreen(
            state = state,
            defaultServer = prefs.getInt(PREF_FIRST_SERVER, 0),
            tapAllowed = { !guarded() },
            onStart = { first, ourServer ->
                if (!guarded()) {
                    prefs.edit().putInt(PREF_FIRST_SERVER, ourServer).apply()
                    store.add(SetStart(first, ourServer))
                    guard()
                    buzzer.tick()
                }
            },
            onBack = { if (match.events.isEmpty()) store.discard() else panel = Panel.UNDO },
        )

        panel == Panel.STATS -> LiveStatsScreen(state, onClose = { panel = Panel.MORE })

        panel == Panel.MORE -> MoreScreen(
            state = state,
            onClose = {
                panel = Panel.NONE
                guard()
            },
            onStats = { panel = Panel.STATS },
            onUndo = undo,
            onSwap = {
                store.add(SwapOurServer)
                panel = Panel.NONE
                guard()
                buzzer.tick()
            },
            onEndSet = {
                store.add(EndSet)
                panel = Panel.NONE
                guard()
                buzzer.setOver()
            },
            onEndMatch = finish,
            askReceiver = match.askReceiver,
            onAskReceiver = {
                val on = !match.askReceiver
                store.setAskReceiver(on)
                prefs.edit().putBoolean(PREF_ASK_RECEIVER, on).apply()
                onAskReceiver(on)
                buzzer.tick()
            },
            onDiscard = {
                panel = Panel.NONE
                store.discard()
            },
        )

        pending != null -> HowScreen(
            serving = state.serving,
            winner = pending?.winner ?: Team.US,
            onPick = { how -> pending?.let { commit(it, how) } },
            onCancel = {
                pending = null
                guard()
            },
        )

        else -> {
            BackHandler { panel = Panel.UNDO }
            RallyScreen(
                state = state,
                notice = notice,
                askReceiver = match.askReceiver,
                onWon = { team, receiver ->
                    if (!guarded()) {
                        pending = Pending(team, receiver)
                        buzzer.tick()
                    }
                },
                onMore = { if (!guarded()) panel = Panel.MORE },
            )
        }
    }
}
