package org.ntust.app.tigerduck.wear.data

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import org.ntust.app.tigerduck.shared.WearProtocol

object SyncRequester {

    /**
     * Asks every connected phone for all it sends. However fresh the schedule is: a library sign-out
     * the phone failed to send leaves no trace here. Failures are silent — the staleness banner is
     * the user-facing signal, and the next start of the app asks again.
     */
    suspend fun request(context: Context) {
        try {
            val nodeIds = Wearable.getNodeClient(context).connectedNodes.await().map { it.id }
            for (nodeId in nodeIds) {
                Wearable.getMessageClient(context)
                    .sendMessage(nodeId, WearProtocol.SyncRequest.PATH, ByteArray(0))
                    .await()
                Log.d(TAG, "sync request sent to $nodeId")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "sync request failed: ${t.javaClass.simpleName}")
        }
    }

    private const val TAG = "WearBridge"
}
