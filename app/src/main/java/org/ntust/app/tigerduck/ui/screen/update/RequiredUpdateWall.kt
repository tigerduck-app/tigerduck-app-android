package org.ntust.app.tigerduck.ui.screen.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.update.UpdateStore

/**
 * [app], or the update page alone while this version must be updated
 * ([org.ntust.app.tigerduck.update.RequiredUpdate]): nothing of the app is composed under it, so
 * neither touch, TalkBack nor a link reaches it. What the app had saved comes back with it once it
 * is free again, as after a rotation.
 *
 * Only [MainActivityHost] shows it; every other page's activity gives way to that one
 * ([closesForRequiredUpdate]).
 */
@Composable
internal fun RequiredUpdateWall(openStore: (Context) -> Unit = { UpdateStore.open(it) }, app: @Composable () -> Unit) {
    // Followed in the background too: the return to the app then draws the right one first.
    val required by RequestStop.stopped.collectAsState()
    val kept = rememberSaveableStateHolder()
    if (required) RequiredUpdatePage(openStore) else kept.SaveableStateProvider("app") { app() }
}

/** What the page says. Its own text, `update_required_blocked_message`, takes this line's place once it is in app-translation. */
@StringRes
private val BLOCKED_MESSAGE = R.string.update_required_message

/**
 * The page of a version no longer served: what happened, and the store the build came from, Play or
 * F-Droid. It cannot be closed and takes no back press, so back leaves the app as from any root page.
 */
@Composable
private fun RequiredUpdatePage(openStore: (Context) -> Unit) {
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            // Whole at the largest text size too.
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        Text(
            stringResource(R.string.update_required_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(BLOCKED_MESSAGE),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp),
        )
        Button(onClick = { openStore(context) }, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
            Text(stringResource(R.string.update_required_action))
        }
    }
}

/**
 * Closes this activity while this version must be updated, now and whenever that comes to be, and
 * says whether it did now: for every activity with a page but [MainActivityHost], from its onCreate,
 * before it draws or loads anything. The student is left on that one's update page: beneath this one
 * in its task, or opened when this one is alone in it and in front. In the background it only closes,
 * which ends a page still loading there.
 */
internal fun ComponentActivity.closesForRequiredUpdate(): Boolean {
    if (RequestStop.isStopped) {
        giveWay(inFront = true)
        return true
    }
    lifecycleScope.launch {
        RequestStop.stopped.first { it }
        giveWay(inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    return false
}

private fun Activity.giveWay(inFront: Boolean) {
    if (inFront && isTaskRoot) startActivity(Intent(this, MainActivityHost::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    finish()
}
