package org.ntust.app.tigerduck.data.preferences

import android.app.LocaleManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager.resolvedSystemLanguage
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

object AppLanguageManager {
    const val SYSTEM = "system"

    // Common tags we special-case for better default matching.
    private const val SIMPLIFIED_CHINESE = "zh-Hans"
    private const val TRADITIONAL_CHINESE = "zh-Hant"

    // Languages an earlier build offered and this one does not ship: Arabic, Persian, Hebrew
    // (also as its old code "iw") and Urdu. A pick of one, with or without a region or script,
    // reads as "Follow system"; the stored value is left alone.
    private val DROPPED_LANGUAGE_CODES = setOf("ar", "fa", "he", "iw", "ur")

    fun normalize(language: String): String {
        if (language == SYSTEM) return SYSTEM

        // Accept any valid BCP-47 tag. We keep this loose because the app
        // ships a large set of Android resource alias directories (values-*)
        // and we don't want to maintain a hard-coded allowlist in Kotlin.
        val parsed = Locale.forLanguageTag(language)
        if (parsed.language.isNullOrBlank() || parsed.language == "und") return SYSTEM
        return if (parsed.language.lowercase() in DROPPED_LANGUAGE_CODES) SYSTEM else language
    }

    /**
     * Returns "zh" or "en" — the course-API language for "Follow system".
     * The NTUST course APIs only serve Chinese and English, so any Sinitic
     * device language maps to "zh" and every other language, translated UI
     * or not, maps to "en".
     */
    fun resolvedSystemLanguage(): String {
        val device = Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()
        return if (isSiniticLanguage(device.language)) "zh" else "en"
    }

    /**
     * The NTUST course APIs only support Chinese and English.
     *
     * - Any Sinitic UI language (Mandarin, Cantonese, Hakka, Min, Wu, Literary
     *   Chinese, …) should map to "zh" so course names render in Mandarin
     *   instead of being run through the English abbreviation map.
     * - Any non-Sinitic UI language should map to "en".
     * - "Follow system" is resolved via [resolvedSystemLanguage].
     */
    fun resolvedCourseApiLanguage(appLanguage: String): String {
        val normalized = normalize(appLanguage)
        if (normalized == SYSTEM) return resolvedSystemLanguage()

        val locale = Locale.forLanguageTag(normalized)
        return if (isSiniticLanguage(locale.language)) "zh" else "en"
    }

    /** ISO 639 codes for the Sinitic family — not just Mandarin (`zh`). */
    private val SINITIC_LANGUAGE_CODES = setOf(
        "zh",   // Mandarin (zh-Hant, zh-Hans, zh-TW, zh-CN, zh-HK, …)
        "yue",  // Cantonese
        "nan",  // Min Nan / Hokkien / Taiwanese
        "hak",  // Hakka
        "wuu",  // Wu / Shanghainese
        "lzh",  // Literary / Classical Chinese
        "cmn",  // explicit Mandarin (rarely used; some BCP-47 strict tags)
        "cdo",  // Min Dong
        "cjy",  // Jin
        "czh",  // Huizhou
        "cpx",  // Pu-Xian Min
        "gan",  // Gan
        "hsn",  // Xiang
        "mnp",  // Min Bei
    )

    private fun isSiniticLanguage(code: String?): Boolean {
        if (code.isNullOrBlank()) return false
        return code.lowercase() in SINITIC_LANGUAGE_CODES
    }

    /**
     * True when a BCP-47 [languageTag] should be shown the app's Chinese
     * copy — the pick for any string the app carries in a `zh` / `en` pair
     * rather than in `values-*` resources (holiday names, "What's new").
     *
     * Matched on the parsed *language subtag* against [SINITIC_LANGUAGE_CODES],
     * never on a `"zh"` string prefix: Cantonese ships as `yue-HK`, which a
     * prefix test misses, and those users then got English copy on a screen
     * whose `values-yue-rHK` strings were Chinese. Sharing the set with
     * [resolvedCourseApiLanguage] is what keeps a Chinese course name from
     * sitting next to an English holiday name.
     */
    fun isChineseLanguageTag(languageTag: String): Boolean =
        isSiniticLanguage(Locale.forLanguageTag(languageTag).language)

    fun isCourseApiEnglish(appLanguage: String): Boolean =
        resolvedCourseApiLanguage(appLanguage) == "en"

    fun apply(language: String) {
        AppCompatDelegate.setApplicationLocales(toLocaleList(language))
    }

    /**
     * The setting that stands for [picked], the language picked for the app (the per-app locale's
     * tags, as `LocaleManager.applicationLocales` gives them, empty for none), or null when
     * [setting] already does (#843). It does when [apply] makes [picked] from it, so an in-app pick
     * read back is never written again, or when the picker shows the pick as the setting's row.
     *
     * Otherwise a pick is the row the app's own picker would select for it among [offered], its
     * tags (`locales_config`), read only then: the phone's Settings hands over its own locale, with a
     * script, a region or extensions the row has not (`zh-Hant-TW` for the picker's `zh-TW`). None
     * picked is "Follow system", and so is a language with no row, as a dropped one reads
     * ([normalize]). With no rows to read, nothing changes.
     */
    fun settingForPick(picked: String, setting: String, offered: () -> List<String>): String? {
        val current = normalize(setting)
        val first = picked.split(',').map(String::trim).firstOrNull(String::isNotEmpty)
            ?: return SYSTEM.takeUnless { current == SYSTEM }
        if (explicitTag(current)?.let { Locale.forLanguageTag(it) == Locale.forLanguageTag(first) } == true) return null
        val rows = offered().ifEmpty { return null }
        val row = offeredRowFor(Locale.forLanguageTag(first), rows) ?: SYSTEM
        return row.takeUnless { it == current }
    }

    /**
     * The row of [rows] the picker would select for [pick]: its own region's (in its script, for
     * Chinese), else for Chinese the region [apply] gives its script, else its language's with no
     * region, else its language's only row.
     */
    private fun offeredRowFor(pick: Locale, rows: List<String>): String? {
        val language = isoLanguage(pick.language)
        val same = rows.map { it to Locale.forLanguageTag(it) }.filter { isoLanguage(it.second.language) == language }
        val script = scriptOf(pick)
        same.firstOrNull { (_, row) -> pick.country.isNotEmpty() && row.country == pick.country && scriptOf(row) == script }
            ?.let { return it.first }
        if (language == "zh") {
            val region = if (script == "Hant") "TW" else "CN"
            same.firstOrNull { it.second.country == region }?.let { return it.first }
        }
        return (same.firstOrNull { it.second.country.isEmpty() } ?: same.singleOrNull())?.first
    }

    // Java's legacy codes ("in", "iw", "ji"), which some JDKs read a tag's language as, and the picker lists ("in").
    private fun isoLanguage(code: String): String = when (val lower = code.lowercase(Locale.ROOT)) {
        "in" -> "id"
        "iw" -> "he"
        "ji" -> "yi"
        else -> lower
    }

    // A tag's script, or for Chinese the one its region implies: Traditional in Taiwan, Hong Kong and Macau.
    internal fun scriptOf(locale: Locale): String = locale.script.ifEmpty {
        when (isoLanguage(locale.language)) {
            "zh" -> if (locale.country in setOf("TW", "HK", "MO")) "Hant" else "Hans"
            "yue" -> "Hant"
            else -> ""
        }
    }

    /**
     * Resolve the user's chosen language to a concrete [Locale] for one-shot
     * use (e.g. notification-channel name lookup before
     * [AppCompatDelegate.setApplicationLocales] takes effect on first launch).
     * Returns null when the user has chosen "Follow system" — callers should
     * fall back to the platform default locale.
     */
    fun resolveExplicitLocale(language: String): Locale? {
        val list = toLocaleList(language)
        if (list.isEmpty) return null
        return list[0]
    }

    /**
     * A [Context] whose resources resolve against the user's chosen language.
     *
     * Needed wherever strings are looked up away from an Activity. Below API 33
     * [AppCompatDelegate.setApplicationLocales] applies the override to Activity
     * configurations only, so an application [Context] — a Hilt
     * `@ApplicationContext`, say — keeps returning the *device* language, and
     * `Locale.getDefault()` keeps reporting it too. On a Chinese-locale phone
     * running the app in English that means Chinese strings on an otherwise
     * English screen.
     *
     * Returns [base] unchanged for "Follow system", where the platform default
     * is already the right answer. A language picked for this app in the
     * phone's own Settings on API 33+ is the setting too ([AppLanguageSync]).
     * On API 33+ that answer lags a switch to "Follow system" until it
     * reaches the process as a configuration change, which is why anything
     * that must follow a switch listens to [UiLanguageMonitor] rather than to
     * the setting itself.
     *
     * A caller that also needs the tag, to pick between `zh`/`en` copy, should
     * read it from the returned context's configuration, so the two cannot
     * come from different languages.
     */
    @android.annotation.SuppressLint("AppBundleLocaleChanges")
    fun localizedContext(base: Context, language: String): Context {
        val locale = resolveExplicitLocale(language) ?: return base
        return inLocale(base, locale)
    }

    /**
     * A [Context] in the language the app's screens show now, for a surface outside them that has
     * to agree with them, as the launcher shortcut's labels. On API 33+ that is the language picked
     * for the app (the per-app locale), whether picked in the app ([apply]) or in the phone's own
     * Settings, read here at once rather than from the [language] setting, which takes a pick made
     * in the phone's Settings at the next configuration change ([AppLanguageSync]); with none
     * picked, the phone's, which [base] has. Below API 33, where no per-app locale exists and
     * AppCompat applies the app's own setting to the Activities alone, it is that setting
     * ([localizedContext]).
     */
    fun uiContext(base: Context, language: String): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return localizedContext(base, language)
        val picked = base.getSystemService(LocaleManager::class.java)?.applicationLocales
        val locale = picked?.takeUnless { it.isEmpty }?.get(0) ?: return base
        return inLocale(base, locale)
    }

    @android.annotation.SuppressLint("AppBundleLocaleChanges")
    private fun inLocale(base: Context, locale: Locale): Context {
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    /**
     * The BCP-47 tag of the language the phone UI renders in, for a second
     * surface that must render the same one — the watch, which cannot read
     * the phone's locale itself.
     *
     * Not [resolvedSystemLanguage]: that picks a *course API* language, and
     * `"zh"` is a fine answer for the API and a wrong one for a UI. Android
     * expands a bare `zh` through CLDR's likely subtags to `zh-Hans-CN`, which
     * matches `values-zh-rCN`, so a watch told `"zh"` by a Traditional Chinese
     * phone rendered Simplified. The same answer sent a Japanese phone's watch
     * `"en"`. Passing on the full tag keeps script and region intact.
     *
     * @param deviceLocale what "Follow system" resolves to; a parameter only so
     *   the JVM tests can supply one.
     */
    fun uiLanguageTag(
        language: String,
        deviceLocale: Locale = Resources.getSystem().configuration.locales[0] ?: Locale.getDefault(),
    ): String = (resolveExplicitLocale(language) ?: deviceLocale).toLanguageTag()

    private fun toLocaleList(language: String): LocaleListCompat =
        explicitTag(language)?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList()

    /** The one tag [apply] picks for [language]; null for "Follow system". */
    internal fun explicitTag(language: String): String? {
        return when (val normalized = normalize(language)) {
            // SYSTEM: empty list lets Android track the device locale live.
            // Pinning a tag here would persist across a system-locale change
            // and make "Follow system" stop following.
            SYSTEM -> null
            // Prefer region defaults so Android can match the generated
            // resource qualifiers (values-zh-rTW / values-zh-rCN).
            TRADITIONAL_CHINESE -> "zh-Hant-TW"
            SIMPLIFIED_CHINESE -> "zh-Hans-CN"
            else -> normalized
        }
    }

    /** The language tags the app's picker offers: `locales_config`, which the phone's Settings offers too. */
    fun offeredLanguageTags(context: Context): List<String> {
        val parser = context.resources.getXml(R.xml.locales_config)
        val tags = mutableListOf<String>()
        parser.use {
            while (true) {
                when (parser.next()) {
                    XmlPullParser.END_DOCUMENT -> return tags
                    XmlPullParser.START_TAG -> {
                        if (parser.name == "locale") {
                            val tag = parser.getAttributeValue(
                                "http://schemas.android.com/apk/res/android",
                                "name",
                            )
                            if (!tag.isNullOrBlank()) tags.add(tag)
                        }
                    }
                }
            }
        }
    }
}
