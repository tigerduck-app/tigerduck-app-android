package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalAutofillManager

/**
 * Keeps the phone's autofill (Google Password Manager or any other service) from offering to save
 * the password a field held: as the field leaves the screen, the autofill session is cancelled, so
 * nothing commits it. The app keeps the password it signs in with itself, and a second copy in a
 * password manager is only noise. While the field is on the screen its session stays, so autofill
 * still fills a password the user already saved.
 *
 * Compose commits the session itself once no field with a content type is left, which a password
 * field always has, as it ends applying the changes that took the last one away; that commit is
 * what brings up the offer. A `DisposableEffect` disposes only after it, so this is a modifier
 * node: a node is detached while its field is taken away, before Compose hears the field is gone.
 */
internal fun Modifier.offersNoPasswordSave(): Modifier = this then NoPasswordSaveElement

private data object NoPasswordSaveElement : ModifierNodeElement<NoPasswordSaveNode>() {
    override fun create() = NoPasswordSaveNode()

    override fun update(node: NoPasswordSaveNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "offersNoPasswordSave"
    }
}

private class NoPasswordSaveNode : Modifier.Node(), CompositionLocalConsumerModifierNode {
    // Detached as the field leaves, deactivated or reused too, still attached while this runs.
    override fun onDetach() {
        currentValueOf(LocalAutofillManager)?.cancel()
    }
}
