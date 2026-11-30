package org.ntust.app.tigerduck.widget.content

import androidx.compose.runtime.Composable
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.background
import androidx.glance.layout.ContentScale
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.AssessmentInk
import org.ntust.app.tigerduck.widget.CourseBlock

/**
 * A course name in a class widget. For a class with an assessment ([isAssessment]), the nearest a
 * widget comes to the app's dashed underline: a widget's text takes no underline of a color or
 * dashes of its own, so the name's background is a dashed line in [AssessmentInk] ([isDark] picks
 * which) along its bottom, as wide as the name. TalkBack reads `course_change_assessment` right
 * after the name. As the iPhone widgets' `CourseName`. TalkBack reads [note] after the name too, for
 * what the widget shows of the class without words, such as a cancellation by its stroke alone.
 *
 * Glance draws a background image as a box around the text, sized by the text, so the name takes
 * no size of its own here, or the dashes would take that size.
 */
@Composable
internal fun WidgetCourseName(
    text: String,
    isAssessment: Boolean,
    isDark: Boolean,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    note: String? = null,
) {
    val assessment = if (isAssessment) LocalContext.current.getString(R.string.course_change_assessment) else null
    val marked = if (isAssessment) {
        GlanceModifier.background(
            ImageProvider(R.drawable.widget_assessment_dashes),
            ContentScale.FillBounds,
            ColorFilter.tint(ColorProvider(AssessmentInk.of(isDark))),
        )
    } else {
        GlanceModifier
    }
    val notes = listOfNotNull(assessment, note)
    val spoken = if (notes.isEmpty()) marked else marked.semantics { contentDescription = (listOf(text) + notes).joinToString(", ") }
    Text(text = text, modifier = spoken, style = style, maxLines = maxLines)
}

/** `course_change_online`, which a widget writes in place of the room of a class held online. */
@Composable
internal fun onlineRoomWord(): String = LocalContext.current.getString(R.string.course_change_online)

/**
 * What a widget writes for a cancelled [block]: `course_card_cancelled`, and after it the note the
 * school gave the cancellation, in the app's language, as `停課 · 錄影授課`; the word alone for none.
 */
@Composable
internal fun cancelledWords(block: CourseBlock?): String {
    val context = LocalContext.current
    val cancelled = context.getString(R.string.course_card_cancelled)
    return block?.cancelledText(cancelled, context.resources.configuration.locales[0]) ?: cancelled
}

/** What TalkBack reads for a cancelled [block]: `course_card_cancelled`, then the note of its cancellation, as [WidgetCourseName] joins its notes. */
@Composable
internal fun spokenCancellation(block: CourseBlock): String {
    val context = LocalContext.current
    return listOfNotNull(context.getString(R.string.course_card_cancelled), block.cancelledNote(context.resources.configuration.locales[0]))
        .joinToString(", ")
}
