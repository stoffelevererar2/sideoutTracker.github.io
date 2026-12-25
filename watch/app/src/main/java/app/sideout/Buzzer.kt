package app.sideout

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator

/** The watch's vibration, so a tap can be felt without looking at the screen. */
class Buzzer(context: Context) {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)

    /** A tap was taken. */
    fun tick() = play(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))

    /** Time to switch sides: three long pulses, hard to miss. */
    fun switchSides() = play(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 300), -1))

    /** A set or the match just ended. */
    fun setOver() = play(VibrationEffect.createOneShot(700, VibrationEffect.DEFAULT_AMPLITUDE))

    private fun play(effect: VibrationEffect) {
        try {
            vibrator?.vibrate(effect)
        } catch (_: RuntimeException) {
            // A watch that refuses to vibrate must not stop the tap from counting.
        }
    }
}
