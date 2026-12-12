package org.ntust.app.tigerduck.data.preferences

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the app's language setting ([AppPreferences.appLanguage]) one with the language picked for
 * the app (#843).
 *
 * On API 33+ the phone's own Settings offers a language per app (the manifest's
 * `android:localeConfig`), and a pick there reaches the screens alone: the in-app Language row,
 * the course API's language, the watch, the backend's push copy and every `localizedContext` kept
 * the old one. So the per-app locale is the one source of truth there, and the setting takes it,
 * as the user's latest choice, at launch and at every configuration change, which is how a pick
 * made while the app runs arrives ([AppLanguageManager.settingForPick]). An in-app pick sets both
 * ([AppLanguageManager.apply]), and its read-back writes nothing, so the two never chase each
 * other. AppCompat's apply at launch was a no-op on API 33+: it reaches the framework through an
 * Activity's delegate, and there is none yet.
 *
 * Until the two have met on this phone ([PerAppLocaleMarker]), a per-app locale with none picked
 * is not taken as "Follow system": an explicit setting from below API 33, which AppCompat applied
 * to the Activities alone and which the system never kept, would be wiped by an upgrade to Android
 * 13. The setting stands, and the system is told it instead ([tell], with no Activity), once; the
 * configuration change that makes reads back as the setting's own pick.
 *
 * Below API 33 there is no per-app locale: the setting is applied at launch, as it always was.
 *
 * The setting is this phone's alone, as on the iPhone: no TigerSync document carries it, and the
 * app keeps no backup. A pick in the phone's Settings changes this device and nothing else.
 */
@Singleton
class AppLanguageSync internal constructor(
    private val prefs: AppPreferences,
    private val sdkInt: Int,
    /** The per-app locale's language tags, empty for none; null when it cannot be read. */
    private val picked: () -> String?,
    /** The tags the app's picker offers ([AppLanguageManager.offeredLanguageTags]). */
    offered: () -> List<String>,
    private val apply: (String) -> Unit = AppLanguageManager::apply,
    /** Sets the per-app locale to these tags without an Activity, API 33+; false when it could not. */
    private val tell: (String) -> Boolean,
) {
    @Inject constructor(@ApplicationContext context: Context, prefs: AppPreferences) : this(
        prefs = prefs,
        sdkInt = Build.VERSION.SDK_INT,
        picked = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perAppLocales(context) else null },
        offered = { AppLanguageManager.offeredLanguageTags(context) },
        tell = { tags -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && setPerAppLocales(context, tags) },
    )

    // Read once, and only when a pick is not the setting's own: the list ships with the app.
    private val offeredTags by lazy(offered)

    /** At launch, before anything reads the setting. */
    fun atLaunch() {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) apply(prefs.appLanguage) else takePick()
    }

    /** At a configuration change of the application's, before what follows the language hears of it. */
    fun onConfigurationChanged() {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) takePick()
    }

    private fun takePick() {
        val picked = picked() ?: return
        val setting = prefs.appLanguage
        if (!prefs.perAppLocale.adopted && picked.isEmpty()) {
            // Their first meeting: the setting stands, and the system is told it.
            val tags = AppLanguageManager.explicitTag(setting)
            if (tags != null && !tell(tags)) return
        } else {
            AppLanguageManager.settingForPick(picked, setting) { offeredTags }?.let { prefs.appLanguage = it }
        }
        prefs.perAppLocale.adopted = true
    }

    private companion object {
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun perAppLocales(context: Context): String? =
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags()

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun setPerAppLocales(context: Context, tags: String): Boolean {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return false
            manager.setApplicationLocales(LocaleList.forLanguageTags(tags))
            return true
        }
    }
}
