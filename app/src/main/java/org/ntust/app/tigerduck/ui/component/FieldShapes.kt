package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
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

/** Where a field's label and text sit inside its shape. */
object FieldDefaults {
    /** Material's own inset, which the rounded box keeps and a side with an icon keeps. */
    private val Inset = 16.dp

    /**
     * A pill's inset at an end without an icon: past the round end of a one-line field (56dp, its
     * ends 28dp round), so the gap a floated label cuts in the outline, 4dp before the label, falls
     * on the straight top and not on the curve. The text moves in with the label.
     */
    val PillInset = 28.dp

    /**
     * How much further than Material's own a field's supporting text sits in: under a pill without
     * a leading icon, as far as its text, so the two line up.
     */
    fun supportingInset(shape: Shape, leading: Boolean): Dp = if (shape == FieldShape && !leading) PillInset - Inset else 0.dp

    /** The padding for a field of [shape], with an icon or not at each end. */
    fun contentPadding(shape: Shape, leading: Boolean, trailing: Boolean): PaddingValues {
        val pill = shape == FieldShape
        return PaddingValues(
            start = if (pill && !leading) PillInset else Inset,
            top = Inset,
            end = if (pill && !trailing) PillInset else Inset,
            bottom = Inset,
        )
    }
}
