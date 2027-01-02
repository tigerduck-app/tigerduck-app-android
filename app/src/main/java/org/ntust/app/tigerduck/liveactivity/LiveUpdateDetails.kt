package org.ntust.app.tigerduck.liveactivity

import android.text.SpannableString
import android.text.Spanned
import android.text.style.TtsSpan
import org.ntust.app.tigerduck.widget.CourseBlock

/**
 * The Live Update's detail lines: the room, the instructor and the time,
 * in that order, leaving out whichever is missing. Plain text, with no emoji
 * in front of each line; one the school changed for the day is marked ([changeMarked]).
 *
 * [withSubtitle] false leaves out the last, for a surface that already shows
 * the content text, which ends with the same subtitle.
 */
internal object LiveUpdateDetails {
    fun lines(snapshot: LiveActivitySnapshot, withSubtitle: Boolean = true): List<CharSequence> =
        listOfNotNull(
            snapshot.locationText?.let { changeMarked(it, snapshot.roomChanged) },
            snapshot.instructor,
            snapshot.subtitle.takeIf { withSubtitle && it.isNotBlank() }?.let { changeMarked(it, snapshot.timeChanged) },
        )
}

/**
 * [value], a class's room or time, led by the widgets' arrows when the school [changed] it for the
 * day: a notification has neither the app's change ink nor its icons. TalkBack reads the value
 * alone, as on the iPhone's Live Activity.
 */
internal fun changeMarked(value: String, changed: Boolean): CharSequence {
    if (!changed) return value
    val marked = "${CourseBlock.MOVED_MARK} $value"
    return SpannableString(marked).apply {
        setSpan(TtsSpan.TextBuilder(value).build(), 0, marked.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
