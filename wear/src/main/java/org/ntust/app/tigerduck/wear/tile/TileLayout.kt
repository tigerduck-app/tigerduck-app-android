package org.ntust.app.tigerduck.wear.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.TypeBuilders
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.NextClassResult
import org.ntust.app.tigerduck.wear.MainActivity
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.ntust.app.tigerduck.wear.inLanguage
import org.ntust.app.tigerduck.wear.ui.clockText
import org.ntust.app.tigerduck.wear.ui.dotLine
import org.ntust.app.tigerduck.wear.ui.weekdayCaptionRes
import java.time.LocalDate

/**
 * What the tile says at one moment: its [label]; the class's [lead], its name while it goes on and
 * its room while it is to come, as on the iPhone's watch; its [details], the rest of its room, name
 * and instructor ([dotLine]); and the class [next] today. Blank where there is none.
 */
internal data class TileText(val label: String, val lead: String = "", val details: String = "", val next: String = "")

/** What the tile says at [minuteOfDay] on [today], in the language the phone synced ([inLanguage]). */
internal fun tileText(context: Context, snapshot: WatchSnapshot, today: LocalDate, minuteOfDay: Int): TileText =
    tileTextIn(context.inLanguage(snapshot.languageTag), snapshot, today, minuteOfDay)

private fun tileTextIn(context: Context, snapshot: WatchSnapshot, today: LocalDate, minuteOfDay: Int): TileText = when {
    snapshot.syncedAtMs == null -> TileText(context.getString(R.string.watch_open_phone_to_sync))
    snapshot.courses.isEmpty() -> TileText(context.getString(R.string.watch_no_courses_synced))
    else -> when (val r = snapshot.nextClass(today, minuteOfDay)) {
        is NextClassResult.Ongoing -> TileText(
            label = context.getString(R.string.watch_now_ends_at, clockText(r.endMinute)),
            lead = r.course.displayName,
            details = dotLine(r.classroom, r.course.instructor),
            next = r.nextToday?.let {
                context.getString(R.string.watch_next_label, it.course.displayName, clockText(it.startMinute))
            }.orEmpty(),
        )

        is NextClassResult.NextToday -> TileText(
            label = context.getString(R.string.watch_starts_at, clockText(r.startMinute)),
            lead = lead(r.classroom, r.course),
            details = detailsToCome(r.classroom, r.course),
        )

        is NextClassResult.NextFuture -> TileText(
            label = if (r.daysAhead == 1) {
                context.getString(R.string.watch_tomorrow_at, clockText(r.startMinute))
            } else {
                val day = context.getString(weekdayCaptionRes(r.weekday))
                context.getString(R.string.watch_weekday_at, day, clockText(r.startMinute))
            },
            lead = lead(r.classroom, r.course),
            details = detailsToCome(r.classroom, r.course),
        )

        NextClassResult.Empty -> TileText(context.getString(R.string.watch_no_upcoming_classes))
    }
}

/** What leads a class to come: where to go, or its name with no room. */
private fun lead(classroom: String, course: Course): String = classroom.ifBlank { course.displayName }

/** What goes under [lead]. */
private fun detailsToCome(classroom: String, course: Course): String =
    dotLine(course.displayName.takeIf { classroom.isNotBlank() }, course.instructor)

/**
 * The tile's layout of [text], each part a text of its own: the label and the lead, then the
 * details and the next class where there are any. The label, the lead and the details wrap to two
 * lines, so a longer language's label ("MAINTENANT · Fin 12:10") keeps its time at a large font
 * size; the next class keeps one. A tap opens the app, [packageName]'s.
 */
internal fun tileLayout(text: TileText, packageName: String): LayoutElementBuilders.Layout {
    val column = LayoutElementBuilders.Column.Builder()
        .addContent(textPart(text.label, WRAPPED_LINES))
        .addContent(textPart(text.lead, WRAPPED_LINES))
        .apply { if (text.details.isNotBlank()) addContent(textPart(text.details, WRAPPED_LINES)) }
        .apply { if (text.next.isNotBlank()) addContent(textPart(text.next, maxLines = 1)) }
        .build()

    val launchClick = ModifiersBuilders.Clickable.Builder()
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setClassName(MainActivity::class.java.name)
                        .setPackageName(packageName)
                        .build()
                )
                .build()
        )
        .build()

    val root = LayoutElementBuilders.Box.Builder()
        .addContent(column)
        .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(launchClick).build())
        .build()

    return LayoutElementBuilders.Layout.Builder().setRoot(root).build()
}

/** The lines the label, the lead and the details may take. */
private const val WRAPPED_LINES = 2

/**
 * One part of the tile's text, in a [LayoutElementBuilders.Text] of its own: a line break inside
 * one would not show past its [maxLines], which is one unless set. Longer, it is cut with an
 * ellipsis at the end. TEXT_OVERFLOW_ELLIPSIZE, which replaces the deprecated ELLIPSIZE_END, needs
 * renderer schema 1.300 and a parent of a set size; this column wraps its content.
 */
@Suppress("DEPRECATION")
private fun textPart(text: String, maxLines: Int): LayoutElementBuilders.LayoutElement =
    LayoutElementBuilders.Text.Builder()
        .setText(TypeBuilders.StringProp.Builder(text).build())
        .setMaxLines(maxLines)
        .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
        .build()
