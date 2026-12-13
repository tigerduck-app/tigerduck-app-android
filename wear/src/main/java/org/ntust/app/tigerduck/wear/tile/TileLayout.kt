package org.ntust.app.tigerduck.wear.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.TypeBuilders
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
 * What the tile says at one moment: its [label], the class's [name], its [details] (the room and
 * the instructor, [dotLine]) and the class [next] today; blank where there is none.
 */
internal data class TileText(val label: String, val name: String = "", val details: String = "", val next: String = "")

/** What the tile says at [minuteOfDay] on [today], in the language the phone synced ([inLanguage]). */
internal fun tileText(context: Context, snapshot: WatchSnapshot, today: LocalDate, minuteOfDay: Int): TileText =
    tileTextIn(context.inLanguage(snapshot.languageTag), snapshot, today, minuteOfDay)

private fun tileTextIn(context: Context, snapshot: WatchSnapshot, today: LocalDate, minuteOfDay: Int): TileText = when {
    snapshot.syncedAtMs == null -> TileText(context.getString(R.string.watch_open_phone_to_sync))
    snapshot.courses.isEmpty() -> TileText(context.getString(R.string.watch_no_courses_synced))
    else -> when (val r = snapshot.nextClass(today, minuteOfDay)) {
        is NextClassResult.Ongoing -> TileText(
            label = context.getString(R.string.watch_now_ends_at, clockText(r.endMinute)),
            name = r.course.displayName,
            details = dotLine(r.classroom, r.course.instructor),
            next = r.nextToday?.let {
                context.getString(R.string.watch_next_label, it.course.displayName, clockText(it.startMinute))
            }.orEmpty(),
        )

        is NextClassResult.NextToday -> TileText(
            label = context.getString(R.string.watch_starts_at, clockText(r.startMinute)),
            name = r.course.displayName,
            details = dotLine(r.classroom, r.course.instructor),
        )

        is NextClassResult.NextFuture -> TileText(
            label = if (r.daysAhead == 1) {
                context.getString(R.string.watch_tomorrow_at, clockText(r.startMinute))
            } else {
                val day = context.getString(weekdayCaptionRes(r.weekday))
                context.getString(R.string.watch_weekday_at, day, clockText(r.startMinute))
            },
            name = r.course.displayName,
            details = dotLine(r.classroom, r.course.instructor),
        )

        NextClassResult.Empty -> TileText(context.getString(R.string.watch_no_upcoming_classes))
    }
}

/**
 * The tile's layout of [text], each part a line of its own: the label and the name, then the
 * details and the next class where there are any. A [LayoutElementBuilders.Text] shows one line,
 * so a part after a line break in the same text would not show. A tap opens the app, [packageName]'s.
 */
internal fun tileLayout(text: TileText, packageName: String): LayoutElementBuilders.Layout {
    val column = LayoutElementBuilders.Column.Builder()
        .addContent(textLine(text.label))
        .addContent(textLine(text.name))
        .apply { if (text.details.isNotBlank()) addContent(textLine(text.details)) }
        .apply { if (text.next.isNotBlank()) addContent(textLine(text.next)) }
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

/** One line of the tile's text: ProtoLayout's [LayoutElementBuilders.Text] shows a single line. */
private fun textLine(text: String): LayoutElementBuilders.LayoutElement =
    LayoutElementBuilders.Text.Builder()
        .setText(TypeBuilders.StringProp.Builder(text).build())
        .build()
