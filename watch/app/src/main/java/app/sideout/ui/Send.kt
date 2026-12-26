package app.sideout.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import app.sideout.core.MatchRecord
import app.sideout.core.Qr
import app.sideout.core.QrCode
import app.sideout.core.Transfer
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The most bytes of the match per code, from fewest codes to biggest squares:
 * these fill a QR code of version 5, 4 and 3 (37, 33 and 29 squares a side).
 */
private val CHUNK_SIZES = listOf(Transfer.MAX_CHUNK, 69, 44)

/** How long each code stays up when the match takes more than one. */
private const val PART_MS = 1000L

/**
 * The code's share of the screen's width. A square that touches a round
 * screen's edge has side 0.71; this leaves white around the corners, which a
 * reader needs to find the code.
 */
private const val CODE_SHARE = 0.66f

/** The codes for one way of cutting the match up. */
private fun layouts(match: MatchRecord): List<List<QrCode>> {
    val bytes = Transfer.pack(match)
    val all = CHUNK_SIZES.mapNotNull { size -> runCatching { Transfer.parts(bytes, size).map(Qr::encode) }.getOrNull() }
    // A short match can come out the same at two sizes; offer each look once.
    return all.distinctBy { it.size to it.maxOf { code -> code.version } }
}

/**
 * Shows a saved match as QR codes for the phone to read: "Scan watch" in the
 * phone app. A long match is several codes shown in turn. A tap cuts the match
 * into more codes with bigger squares, for when the phone will not read them.
 */
@Composable
fun SendScreen(match: MatchRecord, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    KeepScreenOn(true)
    FullBrightness()

    val layouts = remember(match) { layouts(match) }
    var level by remember(match) { mutableIntStateOf(0) }
    val codes = layouts.getOrNull(level)
    if (codes == null) {
        // Nothing that fits a code: there is nothing to show.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var index by remember(codes) { mutableIntStateOf(0) }
    LaunchedEffect(codes) {
        while (codes.size > 1) {
            delay(PART_MS)
            index = (index + 1) % codes.size
        }
    }
    val code = codes[index.coerceIn(0, codes.lastIndex)]
    val canChange = layouts.size > 1

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .pointerInput(layouts) { detectTapGestures { if (canChange) level = (level + 1) % layouts.size } },
    ) {
        Canvas(
            Modifier.fillMaxSize().semantics {
                contentDescription = "QR code ${index + 1} of ${codes.size} for the phone"
            },
        ) {
            val n = code.size
            val side = min(size.width, size.height) * CODE_SHARE
            val left = ((size.width - side) / 2f).roundToInt()
            val top = ((size.height - side) / 2f).roundToInt()
            // Every square starts and ends on a whole pixel, so edges stay sharp.
            fun edge(i: Int) = (i * side / n).roundToInt()
            for (y in 0 until n) {
                var x = 0
                while (x < n) {
                    if (!code.dark(x, y)) {
                        x++
                        continue
                    }
                    var end = x + 1
                    while (end < n && code.dark(end, y)) end++
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset((left + edge(x)).toFloat(), (top + edge(y)).toFloat()),
                        size = Size((edge(end) - edge(x)).toFloat(), (edge(y + 1) - edge(y)).toFloat()),
                    )
                    x = end
                }
            }
        }
        if (canChange) {
            Text(
                if (level < layouts.lastIndex) "Tap for bigger" else "Tap for fewer",
                Modifier.align(Alignment.TopCenter).padding(top = 9.dp),
                color = Color.Black,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (codes.size > 1) {
            Text(
                "${index + 1} / ${codes.size}",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp),
                color = Color.Black,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Turns the screen up all the way while this is on screen: a dim code is hard to read outdoors. */
@Composable
private fun FullBrightness() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = activityOf(view.context)?.window
        val before = window?.attributes?.screenBrightness
        fun set(value: Float) {
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = value } }
        }
        set(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose { set(before ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
}

private fun activityOf(context: Context): Activity? {
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
