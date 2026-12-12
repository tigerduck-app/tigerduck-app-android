package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R

/**
 * "You choose what to share": in Class tables, the info button beside a pen pal opens their page,
 * with the three switches of what they may see and Remove pen pal; a tap on the pen pal's name in
 * the list renames them.
 */
internal fun penPalSharingPage() = WhatsNewPage.Feature(
    id = "pen-pal-sharing",
    visual = WhatsNewVisual.Custom { animate -> PenPalSharingDemo(animate) },
    title = WhatsNewText(en = "You choose what to share", zhHant = "分享什麼由你決定"),
    body = WhatsNewText(
        en = "In the class table list, tap the info button beside a pen pal to turn your live class table, clubs and assignments on or off for them, or remove them. Tap their name to rename them.",
        zhHant = "在課表清單點筆友旁的資訊按鈕，可以分別開關即時課表、社團和作業，也能移除筆友；點筆友的名字可以改暱稱。",
    ),
)

private val sharingDemoDescription = WhatsNewText(
    en = "Demo: in Class tables, which the class table's settings open, the info button beside a pen pal opens their page: Allow to see, with Live class table, Club subscriptions and Assignments, and Remove pen pal under them. Club subscriptions and Assignments turn on. Back in the list, a tap on the pen pal's name opens Rename, and the new nickname is saved.",
    zhHant = "示範：在「課表清單」（從課表設定打開），點筆友旁的資訊按鈕打開對方的頁面：「允許查看」有即時課表更新、訂閱社團、作業三個開關，下面是「移除筆友」。打開「訂閱社團」和「作業」。回到清單，點筆友的名字打開「重新命名」，存下新的暱稱。",
)
private val switchesCaption = WhatsNewText(en = "Choose what each pen pal sees", zhHant = "每位筆友可以看到什麼由你決定")
private val renameCaption = WhatsNewText(en = "Tap the name to rename", zhHant = "點名字就能改暱稱")

/** The nickname the demo gives the pen pal, and someone else's imported class table in the list. */
private val shortNickname = WhatsNewText(en = "Mei", zhHant = "小美")
private val importedPerson = WhatsNewText(en = "Ming", zhHant = "小明")

private const val SHARING_LOOP_MILLIS = 13_000

/** [millis] into the loop, as a part of it. */
private fun at(millis: Int) = millis / SHARING_LOOP_MILLIS.toFloat()

// The steps: Class tables from the settings, the info button, the two switches, back to the list,
// the name, the nickname typed and saved.
private val LIST_TAPPED = at(1_000)
private val INFO_TAPPED = at(2_600)
private val CLUBS_ON = at(4_200)
private val ASSIGNMENTS_ON = at(5_400)
private val BACK = at(6_900)
private val NAME_TAPPED = at(8_300)
private val TYPED = at(9_400)
private val SAVED = at(10_600)
private val RESET = at(12_200)

/** A slide's length, as a part of the loop. */
private val SLIDE = at(360)

@Composable
private fun PenPalSharingDemo(animate: Boolean) {
    // Still: the pen pal's page, Club subscriptions turned on.
    val clock = demoClock(animate, SHARING_LOOP_MILLIS, still = at(4_800))
    val t = { clock.value }
    Column(Modifier.demoDescription(sharingDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        MockScreen { SharingScenes(t) }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(switchesCaption.resolve(), alpha = { window(t(), 0f, BACK + SLIDE) })
            DemoCaption(renameCaption.resolve(), alpha = { window(t(), BACK + SLIDE, 0.99f) })
        }
    }
}

/** The settings, the list sliding in over them, the pen pal's page over it, and the rename. */
@Composable
private fun BoxScope.SharingScenes(t: () -> Float) {
    val reset = { 1f - span(t(), RESET, 0.99f) }
    val list = { span(t(), LIST_TAPPED, LIST_TAPPED + SLIDE) * reset() }
    val page = { span(t(), INFO_TAPPED, INFO_TAPPED + SLIDE) * (1f - span(t(), BACK, BACK + SLIDE)) }
    val renamed = { span(t(), SAVED, SAVED + 0.02f) * reset() }
    MockClassTableSettings(pressed = { id -> if (id == "list") window(t(), LIST_TAPPED - 0.03f, LIST_TAPPED + 0.01f) else 0f })
    ClassTablesList(
        Modifier.graphicsLayer { translationX = (1f - list()) * size.width },
        infoPressed = { window(t(), INFO_TAPPED - 0.03f, INFO_TAPPED + 0.01f) },
        renamed = renamed,
    )
    PenPalPage(
        Modifier.graphicsLayer { translationX = (1f - page()) * size.width },
        clubs = { span(t(), CLUBS_ON, CLUBS_ON + 0.02f) * reset() },
        assignments = { span(t(), ASSIGNMENTS_ON, ASSIGNMENTS_ON + 0.02f) * reset() },
    )
    MockDialog(
        shown = { window(t(), NAME_TAPPED + 0.01f, SAVED + 0.01f, fade = 0.02f) },
        title = stringResource(R.string.class_table_rename_title),
        buttons = listOf(
            MockDialogButton(stringResource(R.string.action_save), "save", confirms = true),
            MockDialogButton(stringResource(R.string.action_cancel)),
        ),
        pressed = { id -> if (id == "save") window(t(), SAVED - 0.025f, SAVED + 0.01f, fade = 0.01f) else 0f },
    ) {
        MockDialogField(
            stringResource(R.string.class_table_nickname),
            value = penPalMei.resolve(),
            typed = shortNickname.resolve(),
            typing = { span(t(), TYPED, TYPED + 0.03f) },
        )
    }
    // Class tables, the info button, the two switches, back, the name, then Save.
    Fingertip("list", shown = { window(t(), at(300), LIST_TAPPED + 0.01f) }, press = { span(t(), LIST_TAPPED - 0.04f, LIST_TAPPED) })
    Fingertip("info", shown = { window(t(), INFO_TAPPED - 0.06f, INFO_TAPPED + 0.01f) }, press = { span(t(), INFO_TAPPED - 0.03f, INFO_TAPPED) })
    Fingertip("clubs", shown = { window(t(), CLUBS_ON - 0.06f, CLUBS_ON + 0.01f) }, press = { span(t(), CLUBS_ON - 0.03f, CLUBS_ON) })
    Fingertip("assignments", shown = { window(t(), ASSIGNMENTS_ON - 0.05f, ASSIGNMENTS_ON + 0.01f) }, press = { span(t(), ASSIGNMENTS_ON - 0.03f, ASSIGNMENTS_ON) })
    Fingertip("page back", shown = { window(t(), BACK - 0.06f, BACK + 0.01f) }, press = { span(t(), BACK - 0.03f, BACK) })
    Fingertip("name", shown = { window(t(), NAME_TAPPED - 0.06f, NAME_TAPPED + 0.01f) }, press = { span(t(), NAME_TAPPED - 0.03f, NAME_TAPPED) })
    Fingertip("save", shown = { window(t(), SAVED - 0.06f, SAVED + 0.01f) }, press = { span(t(), SAVED - 0.03f, SAVED) })
}

/**
 * Class tables: the student's own, then the double tap's section with the pen pal, their info
 * button lit by [infoPressed] and their name the new nickname by [renamed], and an imported class
 * table, each with its drag handle.
 */
@Composable
private fun ClassTablesList(modifier: Modifier, infoPressed: () -> Float, renamed: () -> Float) {
    val colors = MaterialTheme.colorScheme
    MockSettingsPage(stringResource(R.string.class_table_list_title), modifier, back = "list back") {
        MockSettingsCard { ListRow { MockText(penPalJay.resolve(), size = 9.sp) } }
        MockText(
            stringResource(R.string.class_table_list_section_double_tap),
            Modifier.padding(start = 4.dp, top = 2.dp),
            size = 8.sp,
            weight = FontWeight.SemiBold,
            color = colors.primary,
        )
        MockSettingsCard {
            ListRow {
                Box(Modifier.weight(1f)) {
                    Box(Modifier.tapTarget("name")) {
                        MockText(penPalMei.resolve(), Modifier.graphicsLayer { alpha = 1f - renamed() }, size = 9.sp)
                        MockText(shortNickname.resolve(), Modifier.graphicsLayer { alpha = renamed() }, size = 9.sp)
                    }
                }
                Box(
                    Modifier.size(20.dp).tapTarget("info").drawBehind { drawCircle(colors.primary.copy(alpha = 0.16f * infoPressed())) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
                }
                DragHandle()
            }
            HorizontalDivider(color = colors.outlineVariant)
            ListRow {
                MockText(importedPerson.resolve(), Modifier.weight(1f), size = 9.sp)
                DragHandle()
            }
        }
    }
}

@Composable
private fun ListRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(26.dp).padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
private fun DragHandle() {
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
    }
}

/**
 * The pen pal's page, titled with their nickname: their name and student ID, Allow to see with
 * Live class table on and Club subscriptions and Assignments turned on by [clubs] and
 * [assignments], as a pairing starts with them off, then Remove pen pal.
 */
@Composable
private fun PenPalPage(modifier: Modifier, clubs: () -> Float, assignments: () -> Float) {
    val colors = MaterialTheme.colorScheme
    MockSettingsPage(penPalMei.resolve(), modifier, back = "page back") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            MockText(penPalMei.resolve(), size = 11.sp, weight = FontWeight.Bold)
            Box(Modifier.width(56.dp)) { TextLine(1f, height = 4.dp) }
        }
        MockText(
            stringResource(R.string.pen_pal_allow_section),
            Modifier.padding(start = 4.dp, top = 2.dp),
            size = 8.sp,
            weight = FontWeight.SemiBold,
            color = colors.primary,
        )
        MockSettingsCard {
            SwitchRow(stringResource(R.string.pen_pal_switch_live), on = { 1f })
            HorizontalDivider(color = colors.outlineVariant)
            SwitchRow(stringResource(R.string.pen_pal_switch_clubs), on = clubs, target = "clubs")
            HorizontalDivider(color = colors.outlineVariant)
            SwitchRow(stringResource(R.string.pen_pal_switch_assignments), on = assignments, target = "assignments")
        }
        Spacer(Modifier.height(2.dp))
        MockSettingsCard {
            Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                MockText(stringResource(R.string.pen_pal_end), size = 9.sp, color = colors.error)
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, on: () -> Float, target: String? = null) {
    Row(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        MockText(label, Modifier.weight(1f), size = 9.sp)
        MockSwitch(on, if (target != null) Modifier.tapTarget(target) else Modifier)
    }
}
