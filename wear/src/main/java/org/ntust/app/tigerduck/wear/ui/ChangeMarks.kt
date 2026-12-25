package org.ntust.app.tigerduck.wear.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/**
 * What marks a time or room the school changed on Now and Next, as the iPhone's watch
 * `Color.changeInk` does, on a card laid over the watch's black.
 */
val ChangeInkOnDark = Color(0xFFFDBA74)

/** [ChangeInkOnDark] on a pastel card, which is light: the phone's light change ink. */
val ChangeInkOnPastel = Color(0xFF7C2D12)

/** Put before a moved room, as the iPhone's `arrow.left.arrow.right`. */
private const val MOVED_MARK = "⇄"

/** [room] after the moved mark when the school moved the class there; as it is otherwise. */
internal fun roomText(room: String, moved: Boolean): String = if (moved) "$MOVED_MARK $room" else room

/**
 * A Now & Next card's room line, as the iPhone's `ClassCard`: the room alone, bold, in
 * [courseInk], or marked and in [changeInk] when the school moved the class there (an online
 * class among them, its room "Online"). None for a class with no room.
 */
internal fun roomLine(room: String, moved: Boolean, courseInk: Color, changeInk: Color): AnnotatedString? {
    if (room.isBlank() && !moved) return null
    return buildAnnotatedString {
        withStyle(SpanStyle(color = if (moved) changeInk else courseInk, fontWeight = FontWeight.Bold)) {
            append(roomText(room, moved))
        }
    }
}
