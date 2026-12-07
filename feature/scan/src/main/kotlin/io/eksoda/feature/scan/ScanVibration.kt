package io.eksoda.feature.scan

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * A firm double pulse for each saved receipt. The system's "confirm" haptic was too light to
 * notice while holding the phone over a receipt. Nothing on a phone without a vibrator. Marked
 * as touch feedback, so the phone's touch (haptic) feedback setting decides whether and how
 * strongly it plays: off there, it stays off here.
 */
internal class ScanVibration(
    private val vibrator: Vibrator?,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    fun play() {
        val device = vibrator?.takeIf { it.hasVibrator() } ?: return
        val effect = savedEffect(device.hasAmplitudeControl())
        if (hasVibrationAttributes()) {
            val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
            device.vibrate(effect, touch)
        } else {
            // Before Android 13 the system maps sonification to touch feedback's setting.
            @Suppress("DEPRECATION")
            device.vibrate(effect, TOUCH_AUDIO_ATTRIBUTES)
        }
    }

    /** From Android 13 a vibration says its usage in [VibrationAttributes]. */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    private fun hasVibrationAttributes(): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU
}

private val TOUCH_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

/** Two pulses, the second longer: at full strength where the motor can set it. */
internal fun savedEffect(amplitudeControl: Boolean): VibrationEffect = if (amplitudeControl) {
    VibrationEffect.createWaveform(SAVED_TIMINGS, SAVED_AMPLITUDES, NO_REPEAT)
} else {
    VibrationEffect.createWaveform(SAVED_TIMINGS, NO_REPEAT)
}

/** Off, on, off, on, in milliseconds. */
private val SAVED_TIMINGS = longArrayOf(0, 70, 90, 110)

/** The strongest a motor goes (VibrationEffect's amplitudes are 1–255). */
private const val FULL = 255
private val SAVED_AMPLITUDES = intArrayOf(0, FULL, 0, FULL)
private const val NO_REPEAT = -1

@Composable
internal fun rememberScanVibration(): ScanVibration {
    val context = LocalContext.current
    return remember { ScanVibration(context.vibrator()) }
}

private fun Context.vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    getSystemService(VibratorManager::class.java)?.defaultVibrator
} else {
    getSystemService(Vibrator::class.java)
}
