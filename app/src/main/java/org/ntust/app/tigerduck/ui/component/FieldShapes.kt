package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max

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

    /** How far before a floated label Material opens its gap in the outline. */
    private val NotchLead = 4.dp

    /** The least a pill's text sits in from an end without an icon. */
    private val MinPillInset = 28.dp

    /**
     * How tall a one-line field's outline is for a text line [lineHeight] tall: Material's 56dp, or,
     * at a larger text size, the line and Material's 16dp above and below it.
     */
    fun pillHeight(lineHeight: Dp): Dp = max(OutlinedTextFieldDefaults.MinHeight, lineHeight + Inset * 2)

    /**
     * A pill's inset at an end without an icon, for an outline [height] tall: its round end, half its
     * height, and the notch's lead, so the gap a floated label cuts in the outline opens where the
     * curve has met the straight top, however tall a larger text size makes the field. Never under
     * 28dp. The text moves in with the label.
     */
    fun pillInset(height: Dp): Dp = max(MinPillInset, height / 2 + NotchLead)

    /**
     * How much further than Material's own a field's supporting text sits in: under a pill without
     * a leading icon, as far as its text, so the two line up.
     */
    fun supportingInset(shape: Shape, leading: Boolean, height: Dp = OutlinedTextFieldDefaults.MinHeight): Dp =
        if (shape == FieldShape && !leading) pillInset(height) - Inset else 0.dp

    /** The padding for a field of [shape], [height] tall, with an icon or not at each end. */
    fun contentPadding(shape: Shape, leading: Boolean, trailing: Boolean, height: Dp = OutlinedTextFieldDefaults.MinHeight): PaddingValues {
        val pill = shape == FieldShape
        return PaddingValues(
            start = if (pill && !leading) pillInset(height) else Inset,
            top = Inset,
            end = if (pill && !trailing) pillInset(height) else Inset,
            bottom = Inset,
        )
    }
}
