package org.ntust.app.tigerduck.wear

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.wear.complication.ComplicationUpdateWorker
import org.ntust.app.tigerduck.wear.data.PhoneInbox
import org.ntust.app.tigerduck.wear.data.SchedulePersistenceHolder
import org.ntust.app.tigerduck.wear.data.SyncRequester

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        // Apply the cached language tag to a config-overridden base context so
        // every resource lookup in this activity (including the first frame's
        // titles) resolves against the right locale. AppCompatDelegate /
        // LocaleManager also get notified for system-side state (per-app
        // locale persistence, settings UI surface).
        val tag =
            runCatching { SchedulePersistenceHolder.get(newBase).readLanguageTagBlocking() }.getOrNull()
        super.attachBaseContext(newBase.inLanguage(tag))
        if (tag.isNullOrBlank()) return

        // Persist the per-app locale with the platform too so the system
        // settings ("App languages") reflect it and survive process death.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSystemService(LocaleManager::class.java)
                ?.applicationLocales = android.os.LocaleList.forLanguageTags(tag)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WearApp() }
        ComplicationUpdateWorker.ensureScheduled(this)
    }

    override fun onStart() {
        super.onStart()
        // At every return to the front: a change the watch failed to store is not told twice, and one
        // the phone failed to send goes only when the watch asks.
        PhoneInbox.get(this).catchUp()
        lifecycleScope.launch { SyncRequester.request(applicationContext) }
    }
}
