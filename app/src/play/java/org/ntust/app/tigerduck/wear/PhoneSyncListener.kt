package org.ntust.app.tigerduck.wear

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.WearProtocol
import javax.inject.Inject

@AndroidEntryPoint
class PhoneSyncListener : WearableListenerService() {

    @Inject
    lateinit var bridge: WearScheduleBridge

    // The app's, not one that ends with this service: the system may destroy it as soon as the
    // callback returns, and the watch's ask may be how it learns of a sign-out it missed.
    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearProtocol.SyncRequest.PATH) return
        Log.d(TAG, "sync request from watch: ${messageEvent.sourceNodeId}")
        // Sync requests cover *all* phone-pushed state, not just the
        // schedule — republish the library credentials so a freshly
        // paired watch (or one that was cleared) catches up too.
        scope.answerSyncRequest(bridge::publishLibraryCredentials, bridge::publish, bridge::publishTlsPins)
    }

    private companion object {
        const val TAG = "WearBridge"
    }
}

/** Runs each of [publishes] by itself, so one that fails or is slow holds back none of the others. */
internal fun CoroutineScope.answerSyncRequest(vararg publishes: suspend () -> Unit) {
    publishes.forEach { publish -> launch { publish() } }
}
