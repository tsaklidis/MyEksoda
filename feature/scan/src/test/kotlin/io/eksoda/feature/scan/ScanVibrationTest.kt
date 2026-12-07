package io.eksoda.feature.scan

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.Vibrator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class ScanVibrationTest {
    private val vibrator = ApplicationProvider.getApplicationContext<Context>()
        .getSystemService(Vibrator::class.java)

    @Test
    fun aSavedReceiptVibrates() {
        ScanVibration(vibrator).play()

        assertThat(shadowOf(vibrator).isVibrating).isTrue()
    }

    @Test
    fun itIsTouchFeedbackSoThePhonesHapticSettingApplies() {
        ScanVibration(vibrator, Build.VERSION_CODES.TIRAMISU).play()

        val attributes = shadowOf(vibrator).vibrationAttributesFromLastVibration
        assertThat((attributes as VibrationAttributes?)?.usage)
            .isEqualTo(VibrationAttributes.USAGE_TOUCH)
    }

    @Test
    fun beforeAndroid13ItIsSonificationTheSystemTreatsAsTouch() {
        ScanVibration(vibrator, Build.VERSION_CODES.S).play()

        // The platform turns the sonification audio usage into touch feedback.
        val attributes = shadowOf(vibrator).vibrationAttributesFromLastVibration
        assertThat((attributes as VibrationAttributes?)?.usage)
            .isEqualTo(VibrationAttributes.USAGE_TOUCH)
    }

    @Test
    fun aMotorWithoutAmplitudeControlStillGetsThePulses() {
        shadowOf(vibrator).setHasAmplitudeControl(false)

        ScanVibration(vibrator).play()

        assertThat(shadowOf(vibrator).isVibrating).isTrue()
    }

    @Test
    fun aPhoneWithoutAVibratorStaysStill() {
        shadowOf(vibrator).setHasVibrator(false)

        ScanVibration(vibrator).play()
        ScanVibration(null).play()

        assertThat(shadowOf(vibrator).isVibrating).isFalse()
    }
}
