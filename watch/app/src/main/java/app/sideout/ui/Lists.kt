package app.sideout.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Text
import app.sideout.core.How
import app.sideout.core.MatchRecord
import app.sideout.core.MatchState
import app.sideout.core.Stats
import app.sideout.core.Team
import app.sideout.core.computeStats
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A scrolling list that follows the round screen; the bezel scrolls it too. */
@Composable
private fun WatchList(content: ScalingLazyListScope.() -> Unit) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        state = listState,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 26.dp, bottom = 44.dp),
        autoCentering = null,
        content = content,
    )
}

@Composable
fun HomeScreen(
    history: List<MatchRecord>,
    format: Format,
    onFormat: () -> Unit,
    askReceiver: Boolean,
    onAskReceiver: () -> Unit,
    onStart: () -> Unit,
    onOpen: (MatchRecord) -> Unit,
) {
    WatchList {
        item { Title("Sideout") }
        item { PillButton("Start match", onStart, color = Palette.UsFill) }
        item { PillButton(format.label, onFormat, sub = "Tap to change") }
        item { PillButton("Sideout per player", onAskReceiver, sub = if (askReceiver) "On · tap to change" else "Off · tap to change") }
        if (history.isEmpty()) {
            item { Note("Finished matches show up here.") }
        } else {
            item { Section("Matches") }
            items(history, key = { it.id }) { m ->
                val state = remember(m) { m.state() }
                val st = remember(m) { computeStats(state.rallies) }
                PillButton(
                    text = resultText(state),
                    onClick = { onOpen(m) },
                    sub = "${shortDayText(m.startedAt)} · sideout ${pctText(st.sideoutPct)}",
                )
            }
        }
    }
}

/** Opened from the tracking screen: the two numbers that matter most, then the rarely used actions. */
@Composable
fun MoreScreen(
    state: MatchState,
    onClose: () -> Unit,
    onStats: () -> Unit,
    onUndo: () -> Unit,
    onSwap: () -> Unit,
    onEndSet: () -> Unit,
    onEndMatch: () -> Unit,
    askReceiver: Boolean,
    onAskReceiver: () -> Unit,
    onDiscard: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val st = remember(state) { computeStats(state.rallies) }
    WatchList {
        item { Title("Set ${state.set}  ·  ${state.us}–${state.them}") }
        item { TwoStats("Sideout", pctText(st.sideoutPct), "Our serve", pctText(st.breakPct)) }
        item { PillButton("All stats", onStats) }
        item { PillButton("Back to match", onClose, color = Palette.UsFill) }
        item { PillButton("Undo last", onUndo) }
        item { PillButton("Swap our server", onSwap, sub = "Now: ${serverName(state.ourServer)}") }
        item { PillButton("Ask who received", onAskReceiver, sub = if (askReceiver) "On · tap to stop" else "Off · tap to start") }
        item { ConfirmButton("End this set now", onEndSet) }
        item { ConfirmButton("End match and save", onEndMatch) }
        item { ConfirmButton("Discard match", onDiscard) }
    }
}

/** All the numbers for the match so far. */
@Composable
fun LiveStatsScreen(state: MatchState, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val st = remember(state) { computeStats(state.rallies) }
    WatchList {
        item { Title("Match so far") }
        statsItems(st)
        item { PillButton("Back", onClose) }
    }
}

@Composable
fun MatchOverScreen(state: MatchState, onSave: () -> Unit, onUndo: () -> Unit) {
    val st = remember(state) { computeStats(state.rallies) }
    WatchList {
        item { ResultLine(state) }
        item { SetScores(state) }
        item { TwoStats("Sideout", pctText(st.sideoutPct), "Our serve", pctText(st.breakPct)) }
        item { PillButton("Save match", onSave, color = Palette.UsFill) }
        item { PillButton("Undo last rally", onUndo) }
    }
}

/** A saved match: result, the way to the phone, every number, and the way to delete it. */
@Composable
fun FinishedScreen(match: MatchRecord, onClose: () -> Unit, onSend: () -> Unit, onDelete: () -> Unit) {
    BackHandler(onBack = onClose)
    val state = remember(match) { match.state() }
    val st = remember(match) { computeStats(state.rallies) }
    WatchList {
        item { Note(dayText(match.startedAt)) }
        item { ResultLine(state) }
        item { SetScores(state) }
        item { PillButton("Send to phone", onSend, color = Palette.UsFill, sub = "Shows a code to scan") }
        statsItems(st)
        item { PillButton("Back", onClose) }
        item { ConfirmButton("Delete match", onDelete) }
    }
}

private fun ScalingLazyListScope.statsItems(st: Stats) {
    item { BigStat("SIDEOUT", st.sideoutPct, "${st.receivesWon} of ${st.receives} of their serves") }
    item { BigStat("POINTS ON OUR SERVE", st.breakPct, "${st.servesWon} of ${st.serves} of our serves") }
    item {
        val long = st.longWon + st.longLost
        TwoStats("First ball", pctText(st.firstBallPct), "Long rallies", if (long == 0) "–" else "${st.longWon} of $long")
    }
    breakdown("When they serve", st, Team.THEM)
    if (st.receiversKnown > 0) item { Receiving(st) }
    breakdown("When we serve", st, Team.US)
    item { Serving(st) }
}

/** One situation (who served), split into the rallies we won and the ones they won. */
private fun ScalingLazyListScope.breakdown(title: String, st: Stats, serving: Team) {
    val groups = listOf(Team.US, Team.THEM).map { winner ->
        val rows = How.optionsFor(serving, winner).map { it.label to st.count(it) } +
            listOfNotNull(st.unknownFor(serving, winner).takeIf { it > 0 }?.let { "Not recorded" to it })
        winner to rows
    }
    // One scale for both groups, so bar lengths can be compared across them.
    val max = groups.maxOf { (_, rows) -> rows.maxOf { it.second } }.coerceAtLeast(1)
    item { Section(title) }
    groups.forEach { (winner, rows) ->
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                Text(
                    "${if (winner == Team.US) "We won" else "They won"} ${rows.sumOf { it.second }}",
                    color = lineOf(winner),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                rows.forEach { (label, n) -> BarRow(label, n, max, lineOf(winner)) }
            }
        }
    }
}

@Composable
private fun BarRow(label: String, n: Int, max: Int, color: Color) {
    val ink = if (n == 0) Palette.Dim else Color.White
    Column(Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), color = ink, fontSize = 13.sp)
            Text(n.toString(), color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF2C2C2C))) {
            Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color))
        }
    }
}

/** Sideout for each of us, from the serves where the receiver was entered. */
@Composable
private fun Receiving(st: Stats) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Section("Sideout by player")
        st.receivers.forEachIndexed { i, r ->
            Spacer(Modifier.height(4.dp))
            Text(
                "${serverName(i)}: ${pctText(r.sideoutPct)} (${r.won} of ${r.receives})",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "${r.kills} ${if (r.kills == 1) "kill" else "kills"}, ${r.aced} aced",
                color = Palette.Dim,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Serving(st: Stats) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Section("Won on serve")
        st.servers.forEachIndexed { i, s ->
            Spacer(Modifier.height(4.dp))
            Text(
                "${serverName(i)}: ${pctText(s.breakPct)} (${s.won} of ${s.serves})",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "${s.aces} ${if (s.aces == 1) "ace" else "aces"}, ${s.errors} serve ${if (s.errors == 1) "error" else "errors"}",
                color = Palette.Dim,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
}

@Composable
private fun Section(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 6.dp),
        color = Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Note(text: String) {
    Text(text, color = Palette.Dim, fontSize = 12.sp, textAlign = TextAlign.Center)
}

@Composable
private fun BigStat(label: String, pct: Int?, detail: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Palette.Dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(pctText(pct), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = Palette.Dim, fontSize = 12.sp)
    }
}

@Composable
private fun TwoStats(label1: String, value1: String, label2: String, value2: String) {
    Row(Modifier.fillMaxWidth()) {
        listOf(label1 to value1, label2 to value2).forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, color = Palette.Dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ResultLine(state: MatchState) {
    val color = when {
        state.setsUs > state.setsThem -> Palette.Us
        state.setsThem > state.setsUs -> Palette.Them
        else -> Color.White
    }
    Text(resultText(state), color = color, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
}

@Composable
private fun SetScores(state: MatchState) {
    Text(
        state.sets.joinToString("   ") { "${it.us}–${it.them}" },
        color = Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
}

/** "Won 2–1" for a match of several sets, "Lost 17–21" when only one was played. */
fun resultText(state: MatchState): String {
    val verdict = when {
        state.setsUs > state.setsThem -> "Won"
        state.setsThem > state.setsUs -> "Lost"
        else -> "Even"
    }
    val only = state.sets.singleOrNull()
    return if (only != null) "$verdict ${only.us}–${only.them}" else "$verdict ${state.setsUs}–${state.setsThem}"
}

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

fun dayText(epochMs: Long): String = DAY.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

/** Day and month only: short enough to share a line with a result on the smallest screen. */
fun shortDayText(epochMs: Long): String =
    SHORT_DAY.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
