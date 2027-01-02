package org.ntust.app.tigerduck.liveactivity

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TtsSpan
import android.text.style.UnderlineSpan
import org.ntust.app.tigerduck.R

/**
 * The Live Update's title: [snapshot]'s, and for a class with an assessment the nearest a
 * notification comes to the app's dashed underline. A notification draws its text in the
 * system's colors and takes no dashes, so the title is underlined in its own color; TalkBack
 * reads `course_change_assessment` in [localized]'s language right after it. As the iPhone Live
 * Activity's `CourseName`.
 */
internal fun liveUpdateTitle(snapshot: LiveActivitySnapshot, localized: Context): CharSequence {
    if (!snapshot.assessment) return snapshot.title
    val spoken = "${snapshot.title}, ${localized.getString(R.string.course_change_assessment)}"
    return SpannableString(snapshot.title).apply {
        setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(TtsSpan.TextBuilder(spoken).build(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** What the Live Update is counting to, as the status line and vivo's SuperX card begin. */
internal fun liveUpdateStatus(snapshot: LiveActivitySnapshot, localized: Context): String = when (snapshot.scenario) {
    LiveActivityScenario.IN_CLASS -> localized.getString(R.string.live_activity_status_in_class)
    LiveActivityScenario.CLASS_PREPARING -> localized.getString(R.string.live_activity_status_class_preparing)
    LiveActivityScenario.ASSIGNMENT_URGENT -> localized.getString(R.string.live_activity_status_assignment_urgent)
}

/**
 * The one line vivo's SuperX card shows under its countdown: what the countdown is for, and where.
 * Plain text, which drops the title's assessment underline, so an assessment is named after the
 * title instead. The card shows no time but the countdown, so one the school changed comes last.
 */
internal fun superXLine(snapshot: LiveActivitySnapshot, localized: Context): String = listOfNotNull(
    liveUpdateStatus(snapshot, localized),
    snapshot.title,
    localized.getString(R.string.course_change_assessment).takeIf { snapshot.assessment },
    snapshot.locationText?.let { changeMarked(it, snapshot.roomChanged) },
    snapshot.subtitle.takeIf { snapshot.timeChanged && it.isNotBlank() }?.let { changeMarked(it, changed = true) },
).joinToString(" · ")
