package app.sideout.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import app.sideout.core.EndSet
import app.sideout.core.Event
import app.sideout.core.How
import app.sideout.core.MatchState
import app.sideout.core.PlayedRally
import app.sideout.core.Rally
import app.sideout.core.SetStart
import app.sideout.core.SwapOurServer
import app.sideout.core.Team
import kotlinx.coroutines.delay

/** How long the "how did it end" screen waits before it records the rally without a reason. */
const val SKIP_MS = 10_000L

private val GAP = 2.dp

/**
 * The screen that is up during play: the left half is "we won the rally",
 * the right half "they won". The numbers are the score.
 *
 * With [askReceiver] on, the halves are split in two while they serve: the
 * upper part is "I received", the lower part "my partner received". One tap
 * then says both who received and who won. [onWon] gets the receiver, or null.
 */
@Composable
fun RallyScreen(
    state: MatchState,
    notice: String?,
    askReceiver: Boolean,
    onWon: (winner: Team, receiver: Int?) -> Unit,
    onMore: () -> Unit,
) {
    val receiving = askReceiver && state.serving == Team.THEM
    Box(Modifier.fillMaxSize()) {
        if (receiving) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    ReceiveCell(Team.US, 0, onWon, Modifier.weight(1f).fillMaxHeight())
                    ReceiveCell(Team.THEM, 0, onWon, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f)) {
                    ReceiveCell(Team.US, 1, onWon, Modifier.weight(1f).fillMaxHeight())
                    ReceiveCell(Team.THEM, 1, onWon, Modifier.weight(1f).fillMaxHeight())
                }
            }
            HorizontalDivider(Modifier.align(Alignment.Center))
            VerticalDivider(Modifier.align(Alignment.Center))
            ScoreDisc(state.us, state.them, Modifier.align(Alignment.Center))
        } else {
            Row(Modifier.fillMaxSize()) {
                ScoreHalf(Team.US, state, { onWon(it, null) }, Modifier.weight(1f).fillMaxHeight())
                ScoreHalf(Team.THEM, state, { onWon(it, null) }, Modifier.weight(1f).fillMaxHeight())
            }
            VerticalDivider(Modifier.align(Alignment.Center))
        }

        when {
            state.switchSides -> Banner("SWITCH SIDES", Palette.Warn, Modifier.align(Alignment.TopCenter).padding(top = 16.dp))
            notice != null -> Banner(notice, Color.White, Modifier.align(Alignment.TopCenter).padding(top = 16.dp))
            else -> Label(
                if (receiving) "Who received?" else "Set ${state.set}  ·  ${state.setsUs}–${state.setsThem}",
                Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
            )
        }

        // The touch area is larger than the visible pill.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .size(width = 84.dp, height = 46.dp)
                .clickable(onClick = onMore),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(width = 58.dp, height = 28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE6000000)),
                contentAlignment = Alignment.Center,
            ) {
                Text("More", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ScoreHalf(team: Team, state: MatchState, onWon: (Team) -> Unit, modifier: Modifier) {
    val serving = state.serving == team
    Column(
        modifier.background(fillOf(team)).clickable { onWon(team) },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (team == Team.US) "WE" else "THEY",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            (if (team == Team.US) state.us else state.them).toString(),
            color = Color.White,
            fontSize = 58.sp,
            fontWeight = FontWeight.Bold,
        )
        // The line keeps its height when empty, so the number does not jump.
        Text(
            when {
                !serving -> " "
                team == Team.US -> "● ${serverName(state.ourServer)}"
                else -> "● serve"
            },
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * One of the four fields shown while they serve. The column is who won (ours
 * is the left one, as always), the row is which of us received.
 */
@Composable
private fun ReceiveCell(winner: Team, receiver: Int, onWon: (Team, Int?) -> Unit, modifier: Modifier) {
    val top = receiver == 0
    Box(
        modifier.background(fillOf(winner)).clickable { onWon(winner, receiver) },
        contentAlignment = BiasAlignment(0f, if (top) 0.35f else -0.45f),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The upper row also says which column is which.
            if (top) {
                Text(
                    if (winner == Team.US) "WE" else "THEY",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                serverName(receiver),
                color = Color.White,
                fontSize = 16.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * The score in the middle of the four fields. A tap on it does nothing: where
 * the four fields meet, a tap could mean any of them, so it is not guessed.
 */
@Composable
private fun ScoreDisc(us: Int, them: Int, modifier: Modifier = Modifier) {
    val text = "$us–$them"
    Box(
        modifier.size(54.dp).clip(CircleShape).background(Color.Black).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontSize = if (text.length >= 5) 14.sp else 16.sp, fontWeight = FontWeight.Bold)
    }
}

/** Small white text on a black pill, readable on top of any colour or line. */
@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xE6000000))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

// The dividers are only drawn. They take no touches, so a tap on a line goes
// to the area underneath and there is no dead strip between two buttons.
@Composable
private fun VerticalDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(GAP).background(Color.Black))
}

@Composable
private fun HorizontalDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(GAP).background(Color.Black))
}

@Composable
private fun Banner(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().background(color).padding(vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Second tap: how the rally ended. Three or four big areas, depending on who
 * served and who won. The most common ending gets the largest area. Doing
 * nothing records the rally without a reason once the ring has run out.
 */
@Composable
fun HowScreen(serving: Team, winner: Team, onPick: (How) -> Unit, onCancel: () -> Unit) {
    val options = remember(serving, winner) { How.optionsFor(serving, winner) }
    val color = fillOf(winner)
    BackHandler(onBack = onCancel)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (options.size >= 4) {
                Row(Modifier.weight(1f)) {
                    HowCell(options[0], color, BiasAlignment(0.16f, 0.16f), onPick, Modifier.weight(1f).fillMaxHeight())
                    HowCell(options[1], color, BiasAlignment(-0.16f, 0.16f), onPick, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f)) {
                    HowCell(options[2], color, BiasAlignment(0.16f, -0.16f), onPick, Modifier.weight(1f).fillMaxHeight())
                    HowCell(options[3], color, BiasAlignment(-0.16f, -0.16f), onPick, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Row(Modifier.weight(1f)) {
                    HowCell(options[1], color, BiasAlignment(0.16f, 0.2f), onPick, Modifier.weight(1f).fillMaxHeight())
                    HowCell(options[2], color, BiasAlignment(-0.16f, 0.2f), onPick, Modifier.weight(1f).fillMaxHeight())
                }
                HowCell(options[0], color, BiasAlignment(0f, 0.05f), onPick, Modifier.weight(1f).fillMaxWidth(), big = true)
            }
        }
        HorizontalDivider(Modifier.align(Alignment.Center))
        // With three options the lower half is one area, so the line stops at the middle.
        VerticalDivider(
            if (options.size >= 4) Modifier.align(Alignment.Center)
            else Modifier.align(Alignment.TopCenter).fillMaxHeight(0.5f),
        )
        SkipButton(onSkip = { onPick(How.UNKNOWN) }, Modifier.align(Alignment.Center))
    }
}

@Composable
private fun HowCell(
    how: How,
    color: Color,
    labelAt: Alignment,
    onPick: (How) -> Unit,
    modifier: Modifier,
    big: Boolean = false,
) {
    Box(modifier.background(color).clickable { onPick(how) }, contentAlignment = labelAt) {
        Text(
            if (big) how.label else watchLabel(how),
            color = Color.White,
            fontSize = if (big) 20.sp else 15.sp,
            lineHeight = if (big) 24.sp else 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SkipButton(onSkip: () -> Unit, modifier: Modifier = Modifier) {
    var left by remember { mutableFloatStateOf(1f) }
    val skip by rememberUpdatedState(onSkip)
    // Counted on the frame clock rather than as an animation, so it also runs
    // when the watch has animations switched off.
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (left > 0f) {
            val now = withFrameNanos { it }
            left = 1f - (now - start) / (SKIP_MS * 1_000_000f)
        }
        skip()
    }
    Box(
        modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .clickable(onClick = onSkip)
            .drawBehind {
                val w = 3.dp.toPx()
                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 360f * left.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    style = Stroke(width = w),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("Skip", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Before each set, one screen with two things to fill in: which team serves
 * first (top row) and which of us serves first (bottom row). The round button
 * in the middle starts the set once the serving team is chosen.
 *
 * The serving team is never guessed. Our first server starts as [defaultServer].
 */
@Composable
fun SetStartScreen(
    state: MatchState,
    defaultServer: Int,
    tapAllowed: () -> Boolean,
    onStart: (first: Team, ourServer: Int) -> Unit,
    onBack: () -> Unit,
) {
    var first by remember(state.set) { mutableStateOf<Team?>(null) }
    var server by remember(state.set) { mutableIntStateOf(defaultServer.coerceIn(0, 1)) }
    val picked = first
    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f)) {
                PickCell(
                    "We\nserve", Palette.UsFill, picked == Team.US, picked == Team.THEM,
                    BiasAlignment(0f, 0.2f), { if (tapAllowed()) first = Team.US },
                    Modifier.weight(1f).fillMaxHeight(),
                )
                PickCell(
                    "They\nserve", Palette.ThemFill, picked == Team.THEM, picked == Team.US,
                    BiasAlignment(0f, 0.2f), { if (tapAllowed()) first = Team.THEM },
                    Modifier.weight(1f).fillMaxHeight(),
                )
            }
            Row(Modifier.weight(1f)) {
                PickCell(
                    serverName(0), Palette.UsFill, server == 0, server != 0,
                    BiasAlignment(0f, -0.5f), { if (tapAllowed()) server = 0 },
                    Modifier.weight(1f).fillMaxHeight(),
                )
                PickCell(
                    serverName(1), Palette.UsFill, server == 1, server != 1,
                    BiasAlignment(0f, -0.5f), { if (tapAllowed()) server = 1 },
                    Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        HorizontalDivider(Modifier.align(Alignment.Center))
        VerticalDivider(Modifier.align(Alignment.Center))
        Label(
            if (picked == null) "Who serves?" else "Set ${state.set + 1}",
            Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
        )
        Label("Our first server", Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
        StartButton(
            enabled = picked != null,
            onClick = { if (picked != null) onStart(picked, server) },
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

/**
 * One of two options in a row. The chosen one gets a tick, and the other one
 * goes dark. Before anything is chosen both are shown at full strength.
 */
@Composable
private fun PickCell(
    label: String,
    color: Color,
    selected: Boolean,
    dimmed: Boolean,
    labelAt: Alignment,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier
            .background(if (dimmed) lerp(color, Color.Black, 0.62f) else color)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = labelAt,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The tick keeps its place when it is not shown, so the label does not move.
            Box(
                Modifier.size(14.dp).drawBehind {
                    if (selected) {
                        val w = 2.5.dp.toPx()
                        val knee = Offset(size.width * 0.4f, size.height * 0.82f)
                        drawLine(Color.White, Offset(size.width * 0.1f, size.height * 0.52f), knee, w, StrokeCap.Round)
                        drawLine(Color.White, knee, Offset(size.width * 0.92f, size.height * 0.2f), w, StrokeCap.Round)
                    }
                },
            )
            Text(
                label,
                color = if (dimmed) Color.White.copy(alpha = 0.6f) else Color.White,
                fontSize = 15.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StartButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(60.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(2.dp)
            .clip(CircleShape)
            .background(if (enabled) Color.White else Color(0xFF2A2A2A)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Start",
            color = if (enabled) Color.Black else Color(0xFF8A8A8A),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Shown when the back button is pressed during play. The button is easy to
 * press by accident with a bent wrist, so undoing takes one deliberate tap
 * on the screen as well. Leaving it alone closes it again.
 */
@Composable
fun UndoScreen(what: String, action: String, onUndo: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(Unit) {
        delay(5000)
        close()
    }
    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(what, color = Palette.Dim, fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        PillButton(text = action, onClick = onUndo, color = Palette.Warn, textColor = Color.Black)
        Spacer(Modifier.height(6.dp))
        PillButton(text = "Keep", onClick = onClose)
    }
}

/** What the last entry was, and what the undo button should say. */
fun undoPrompt(last: Event?, lastRally: PlayedRally?): Pair<String, String> = when (last) {
    is Rally -> (
        if (lastRally == null) "Last rally"
        else "Last: ${lastRally.usAfter}–${lastRally.themAfter}, ${if (lastRally.winner == Team.US) "we won" else "they won"}"
        ) to "Undo it"
    is SetStart -> "No rally in this set yet" to "Back to set start"
    SwapOurServer -> "Last: server swapped" to "Undo it"
    EndSet -> "Last: set ended early" to "Undo it"
    null -> "Nothing to undo" to "Close"
}
