package org.ntust.app.tigerduck.ui.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.ntust.app.tigerduck.data.preferences.AppPreferences

object Haptics {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface PrefsEntryPoint {
        fun appPreferences(): AppPreferences
    }

    fun perform(context: Context, scenario: HapticScenario) {
        val (strengthPct, durationMs) = if (scenario.userTunable) {
            val prefs = preferences(context)
            prefs.hapticStrength(scenario) to prefs.hapticDurationMs(scenario)
        } else {
            scenario.defaultStrengthPct to scenario.defaultDurationMs
        }
        // Tunable scenarios go through createOneShot so the user's duration
        // slider actually changes the vibration length — primitive TICK/CLICK
        // ignore caller-supplied durations on API 30+.
        val forceOneShot = scenario.forceOneShot || scenario.userTunable
        vibrate(context, strengthPct, durationMs, forceOneShot = forceOneShot)
    }

    /**
     * A step of a pull to refresh, fifty to a pull: the system's own tick for steps this close
     * together, from Android 14 on. Older systems have none short enough, and fifty vibrations of
     * ours would run into one buzz, so there only the pull's end is felt. Off with that one.
     */
    fun pullStep(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (preferences(view.context).hapticStrength(HapticScenario.PullToRefresh) <= 0) return
        view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
    }

    private fun preferences(context: Context): AppPreferences =
        EntryPointAccessors.fromApplication(context.applicationContext, PrefsEntryPoint::class.java).appPreferences()

    fun previewCustom(context: Context, strengthPct: Int, durationMs: Int) {
        vibrate(context, strengthPct, durationMs, forceOneShot = true)
    }

    /**
     * A settings slider moving onto its next step. A fixed feel, the
     * defaults of [HapticScenario.TimeSliderTick], not that scenario's
     * user-tuned strength: the home-screen time slider and these sliders are
     * unrelated, and one shared tunable would couple them. The system's
     * touch-feedback switch still silences it.
     */
    fun sliderStep(context: Context) {
        previewCustom(
            context,
            HapticScenario.TimeSliderTick.defaultStrengthPct,
            HapticScenario.TimeSliderTick.defaultDurationMs,
        )
    }

    private fun vibrate(
        context: Context,
        strengthPct: Int,
        durationMs: Int,
        forceOneShot: Boolean
    ) {
        if (strengthPct <= 0) return
        if (!systemHapticsEnabled(context)) return

        try {
            val vibrator = resolveVibrator(context) ?: return
            val effect = buildEffect(vibrator, strengthPct, durationMs, forceOneShot)
            vibrator.vibrate(effect)
        } catch (_: Exception) {
            // Vibrator not available or denied; silently no-op (matches prior behavior).
        }
    }

    private fun resolveVibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    // Deprecated in API 35 with no direct replacement: View.performHapticFeedback
    // auto-respects this setting, but we call Vibrator.vibrate() directly with
    // custom amplitudes, so we still need to gate on the user preference manually.
    @Suppress("DEPRECATION")
    private fun systemHapticsEnabled(context: Context): Boolean = try {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.HAPTIC_FEEDBACK_ENABLED,
            1,
        ) != 0
    } catch (_: Exception) {
        true
    }

    private fun buildEffect(
        vibrator: Vibrator,
        strengthPct: Int,
        durationMs: Int,
        forceOneShot: Boolean,
    ): VibrationEffect {
        val scale = (strengthPct.coerceIn(1, 100)) / 100f
        val safeDuration = durationMs.coerceAtLeast(1).toLong()

        if (!forceOneShot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val primitive = if (durationMs <= TICK_THRESHOLD_MS) {
                VibrationEffect.Composition.PRIMITIVE_TICK
            } else {
                VibrationEffect.Composition.PRIMITIVE_CLICK
            }
            if (vibrator.areAllPrimitivesSupported(primitive)) {
                return VibrationEffect.startComposition()
                    .addPrimitive(primitive, scale)
                    .compose()
            }
        }

        val amplitude = if (vibrator.hasAmplitudeControl()) {
            (strengthPct * 255 / 100).coerceIn(1, 255)
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        return VibrationEffect.createOneShot(safeDuration, amplitude)
    }

    internal const val TICK_THRESHOLD_MS = 10
}
