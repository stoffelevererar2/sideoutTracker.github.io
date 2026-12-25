package app.sideout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import app.sideout.core.How
import app.sideout.core.Rules
import app.sideout.core.Team
import kotlinx.coroutines.delay

/** Blue is us and orange is them, on every screen, the same as in the phone app. */
object Palette {
    val Us = Color(0xFF338CED)
    val Them = Color(0xFFE76624)
    val UsFill = Color(0xFF1757AC)
    val ThemFill = Color(0xFFB4480F)
    val Warn = Color(0xFFFBB315)
    val Danger = Color(0xFFE5554F)
    val Surface = Color(0xFF242424)
    val Dim = Color(0xFFB4B4B4)
}

fun fillOf(team: Team): Color = if (team == Team.US) Palette.UsFill else Palette.ThemFill

fun lineOf(team: Team): Color = if (team == Team.US) Palette.Us else Palette.Them

/** A match format the start screen offers. */
data class Format(val label: String, val rules: Rules)

val FORMATS = listOf(
    Format("Best of 3 to 21", Rules()),
    Format("1 set to 21", Rules(bestOf = 1)),
    Format("1 set to 15", Rules(bestOf = 1, setPoints = 15, switchEvery = 5)),
)

/** Short labels with the line breaks chosen by hand, to fit a quarter of a round screen. */
fun watchLabel(how: How): String = when (how) {
    How.THEIR_ERROR -> "Their\nerror"
    How.SERVE_ERROR -> "Serve\nerror"
    How.TRANSITION_ERROR, How.ATTACK_ERROR -> "Our\nerror"
    How.THEIR_SERVE_ERROR -> "Their\nserve\nerror"
    How.RALLY_WIN -> "Rally\nwin"
    How.THEIR_DEFENSE -> "Their\ndefense"
    else -> how.label
}

fun serverName(index: Int): String = if (index == 1) "Partner" else "Me"

fun pctText(p: Int?): String = if (p == null) "–" else "$p%"

/** Keeps the screen from switching off while this is on screen. */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** A wide, tall button for lists. Nothing on the watch is smaller than this. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Palette.Surface,
    textColor: Color = Color.White,
    sub: String? = null,
) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (sub != null) {
                Text(sub, color = Palette.Dim, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** A button for things that cannot be taken back: the first tap arms it, the second does it. */
@Composable
fun ConfirmButton(text: String, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(3000)
            armed = false
        }
    }
    PillButton(
        text = if (armed) "Tap again to confirm" else text,
        onClick = { if (armed) onConfirm() else armed = true },
        modifier = modifier,
        color = if (armed) Palette.Danger else Palette.Surface,
        textColor = if (armed) Color.Black else Palette.Danger,
    )
}
