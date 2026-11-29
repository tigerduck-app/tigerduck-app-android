package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Every one-line input's shape, a search field's beside its [SearchFieldIcon], a dialog's, a
 * sheet's or a page's: a pill, its ends as round as the field is tall, so a box to type in reads as
 * one at a glance on every screen. The What's New demos draw their mock fields in it too.
 */
val FieldShape = RoundedCornerShape(percent = 50)

/**
 * The shape of an input that grows past one line, as a mail's body or its recipients' bubbles,
 * which a pill's round ends would clip: corners as round as Material's large shape (16dp), as the
 * app's sheets and larger cards are.
 */
val MultilineFieldShape = RoundedCornerShape(16.dp)
