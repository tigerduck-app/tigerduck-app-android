package org.ntust.app.tigerduck.wear

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * This context in the language the phone synced ([tag], [org.ntust.app.tigerduck.wear.data.WatchSnapshot.languageTag]),
 * so its strings are the ones the app shows; as it is with no tag, or once it is in that language.
 * The app's screens take it at start ([MainActivity.attachBaseContext]). The complication and the
 * tile word theirs with it too: before API 33 the per-app language the activity sets reaches only
 * activities, and a service's own configuration follows the watch's language.
 */
internal fun Context.inLanguage(tag: String?): Context {
    if (tag.isNullOrBlank()) return this
    val locale = Locale.forLanguageTag(tag)
    if (resources.configuration.locales[0] == locale) return this
    val config = Configuration(resources.configuration)
    config.setLocale(locale)
    return createConfigurationContext(config)
}
