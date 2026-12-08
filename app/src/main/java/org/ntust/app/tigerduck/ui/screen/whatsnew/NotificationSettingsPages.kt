package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R

/**
 * "Bulletin push and Moodle notifications": Bulletin notifications has the device's push switch,
 * with the rules under it while it is on, and Moodle notifications edits Moodle's own preferences.
 * A build without push ([hasPush] false, F-Droid's) has only the Moodle half.
 */
internal fun notificationSettingsPage(hasPush: Boolean) = WhatsNewPage.Feature(
    id = "notification-settings",
    visual = WhatsNewVisual.Custom { animate -> NotificationSettingsDemo(animate, hasPush) },
    title = if (hasPush) {
        WhatsNewText(en = "Bulletin push and Moodle notifications", zhHant = "公告推播開關、Moodle 通知")
    } else {
        WhatsNewText(en = "Moodle notifications in the app", zhHant = "在 App 裡設定 Moodle 通知")
    },
    body = if (hasPush) {
        WhatsNewText(
            en = "In Settings › Notifications › Notification switches and settings, Bulletin notifications now has a push switch: turn it on, then choose which bulletins to get.\nMoodle notifications sets Moodle's own notification preferences, right in the app.",
            zhHant = "在「設定 › 通知 › 通知開關及設定」裡，「公告通知」多了推播開關，打開後再設定要收哪些公告。\n「Moodle 通知」可以直接在 App 裡調整 Moodle 的通知偏好。",
        )
    } else {
        WhatsNewText(
            en = "In Settings › Notifications › Notification switches and settings › Moodle notifications, set Moodle's own notification preferences right in the app.",
            zhHant = "在「設定 › 通知 › 通知開關及設定 › Moodle 通知」裡，可以直接在 App 裡調整 Moodle 的通知偏好。",
        )
    },
)

private val pushDemoDescription = WhatsNewText(
    en = "Demo: from Settings, Notifications, Notification switches and settings, Bulletin notifications: the push switch turns on, and the notification rules show under it. Then back, Moodle notifications lists Moodle's own preferences, and Subscribed forum posts turns on.",
    zhHant = "示範：從設定的「通知」進入「通知開關及設定」的「公告通知」，打開推播開關，下方出現通知規則。接著返回並進入「Moodle 通知」，列出 Moodle 自己的通知偏好，打開「已訂閱的討論區文章」。",
)
private val moodleDemoDescription = WhatsNewText(
    en = "Demo: from Settings, Notifications, Notification switches and settings, Moodle notifications lists Moodle's own preferences, and Subscribed forum posts turns on.",
    zhHant = "示範：從設定的「通知」進入「通知開關及設定」的「Moodle 通知」，列出 Moodle 自己的通知偏好，打開「已訂閱的討論區文章」。",
)
private val pushCaption = WhatsNewText(en = "Bulletin push, on or off", zhHant = "公告推播可以開關")
private val moodleCaption = WhatsNewText(en = "Moodle's notifications, in the app", zhHant = "在 App 裡設定 Moodle 通知")

// What Moodle names its own methods and preferences: the mock's, in the demo's language.
private val mobileMethod = WhatsNewText(en = "Mobile", zhHant = "行動裝置")
private val emailMethod = WhatsNewText(en = "Email", zhHant = "電子郵件")
private val assignmentComponent = WhatsNewText(en = "Assignment", zhHant = "作業")
private val assignmentNotifications = WhatsNewText(en = "Assignment notifications", zhHant = "作業通知")
private val forumComponent = WhatsNewText(en = "Forum", zhHant = "討論區")
private val forumPosts = WhatsNewText(en = "Subscribed forum posts", zhHant = "已訂閱的討論區文章")
private val forumDigests = WhatsNewText(en = "Forum digests", zhHant = "討論區摘要")

// Rules a student might keep, the mock's.
private val scholarshipRule = WhatsNewText(en = "Scholarships", zhHant = "獎助學金")
private val courseRule = WhatsNewText(en = "Academic Affairs · Courses", zhHant = "教務處 · 選課")

private const val PUSH_FEATURE_MILLIS = 8_000
private const val MOODLE_FEATURE_MILLIS = 4_000

// The scene's steps with push, as parts of its own run: the switch, the rules, back to the list,
// Moodle notifications, and its switch.
private const val PUSH_ON = 0.12f
private const val BACK = 0.42f
private const val MOODLE_TAPPED = 0.59f
private const val MOODLE_IN = 0.64f
private const val FORUM_ON = 0.80f

// Without push the scene is the Moodle page alone.
private const val FORUM_ON_ALONE = 0.45f

/** The tapped row on the notification switches: Bulletin notifications with push, else Moodle notifications. */
private const val BULLETINS_ROW = 2
private const val MOODLE_ROW = 4

@Composable
private fun NotificationSettingsDemo(animate: Boolean, hasPush: Boolean) {
    val switches = PathStop(
        title = stringResource(R.string.settings_notification_switches),
        section = null,
        rows = listOf(
            stringResource(R.string.live_activity_channel_name),
            stringResource(R.string.settings_assignment_due_reminder),
            stringResource(R.string.bulletin_notifications_title),
            stringResource(R.string.school_mail_settings_notifications),
            stringResource(R.string.moodle_notification_settings_title),
        ),
        tapped = if (hasPush) BULLETINS_ROW else MOODLE_ROW,
        scrolled = false,
    )
    PathDemo(
        description = (if (hasPush) pushDemoDescription else moodleDemoDescription).resolve(),
        animate = animate,
        featureMillis = if (hasPush) PUSH_FEATURE_MILLIS else MOODLE_FEATURE_MILLIS,
        start = PathStart.SettingsGear,
        stops = listOf(
            PathStop(
                title = stringResource(R.string.feature_settings),
                section = stringResource(R.string.settings_section_notifications),
                rows = listOf(
                    stringResource(R.string.notification_permission_settings_nav_title),
                    stringResource(R.string.settings_notification_switches),
                ),
                tapped = 1,
            ),
            switches,
        ),
        // Still: with push, the switch on and the rules under it; without, the forum posts on.
        featureStill = if (hasPush) 0.30f else 0.80f,
        below = { ft ->
            if (hasPush) DemoCaption(pushCaption.resolve(), alpha = { window(ft(), 0f, BACK + 0.04f) })
            DemoCaption(moodleCaption.resolve(), alpha = { if (hasPush) window(ft(), BACK + 0.04f, 1f) else 1f })
        },
    ) { ft ->
        if (hasPush) PushThenMoodle(ft, switches.withTapped(MOODLE_ROW)) else MoodleScene(ft, forumOn = FORUM_ON_ALONE)
    }
}

private fun PathStop.withTapped(row: Int) = PathStop(title, section, rows, row, scrolled)

/**
 * With push: Bulletin notifications, its switch turned on and its rules shown; then back on the
 * notification switches, where Moodle notifications is tapped, and its page in from the right.
 */
@Composable
private fun PushThenMoodle(ft: () -> Float, switches: PathStop) {
    val on = { span(ft(), PUSH_ON, PUSH_ON + 0.04f) }
    BulletinScene(on, rules = { span(ft(), PUSH_ON + 0.03f, PUSH_ON + 0.12f) })
    Fingertip("push", shown = { window(ft(), 0.02f, PUSH_ON + 0.02f) }, press = { span(ft(), PUSH_ON - 0.04f, PUSH_ON) })
    // Back: the list in from the left, over the page it opened. Hidden before: while the scene
    // waits off to the right for the way to it, a list a width to its left would be on the screen.
    StopScreen(
        switches,
        Modifier.graphicsLayer {
            alpha = if (ft() >= BACK) 1f else 0f
            translationX = -(1f - span(ft(), BACK, BACK + 0.05f)) * size.width
        },
        scroll = { 0f },
        tapped = { window(ft(), MOODLE_TAPPED - 0.03f, MOODLE_IN) },
    )
    Fingertip(110.dp, rowCenter(switches), shown = { window(ft(), BACK + 0.07f, MOODLE_TAPPED + 0.01f) }, press = { span(ft(), MOODLE_TAPPED - 0.04f, MOODLE_TAPPED) })
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = (1f - span(ft(), MOODLE_TAPPED, MOODLE_IN)) * size.width }) {
        MoodleScene(ft, forumOn = FORUM_ON)
    }
}

/** Bulletin notifications: the push switch, on by [on], and the rules under it, shown by [rules]. */
@Composable
private fun BulletinScene(on: () -> Float, rules: () -> Float) {
    val colors = MaterialTheme.colorScheme
    SettingsPage(stringResource(R.string.bulletin_notifications_title)) {
        NoticeSection(stringResource(R.string.bulletin_push_settings_header))
        NoticeCard {
            NoticeSwitch(stringResource(R.string.bulletin_push_status_label), on, target = "push")
            Box(Modifier.padding(bottom = 6.dp)) { TextLine(0.8f, height = 4.dp) }
        }
        Column(
            Modifier.graphicsLayer {
                alpha = rules()
                translationY = (1f - rules()) * -8.dp.toPx()
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NoticeSection(stringResource(R.string.bulletin_rules_header))
            NoticeCard {
                RuleRow(scholarshipRule.resolve())
                RuleRow(courseRule.resolve())
                Box(Modifier.height(22.dp), contentAlignment = Alignment.CenterStart) {
                    MockText(stringResource(R.string.bulletin_rule_add_action), size = 10.sp, color = colors.primary)
                }
            }
        }
    }
}

/**
 * Moodle notifications: the method picker, Mobile chosen, then Moodle's components and their
 * switches, Subscribed forum posts turned on at [forumOn] of [ft].
 */
@Composable
private fun MoodleScene(ft: () -> Float, forumOn: Float) {
    val on = { span(ft(), forumOn, forumOn + 0.04f) }
    SettingsPage(stringResource(R.string.moodle_notification_settings_title)) {
        MethodPicker()
        NoticeSection(assignmentComponent.resolve())
        NoticeCard { NoticeSwitch(assignmentNotifications.resolve(), on = { 1f }) }
        NoticeSection(forumComponent.resolve())
        NoticeCard {
            NoticeSwitch(forumPosts.resolve(), on, target = "forum")
            NoticeSwitch(forumDigests.resolve(), on = { 0f })
        }
    }
    Fingertip("forum", shown = { window(ft(), forumOn - 0.12f, forumOn + 0.02f) }, press = { span(ft(), forumOn - 0.04f, forumOn) })
}

/** A settings page: the back arrow and [title], over what [content] lists. */
@Composable
private fun SettingsPage(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            MockText(title, size = 12.sp, weight = FontWeight.Bold)
        }
        content()
    }
}

/** Moodle's methods as the page's segmented buttons, the first chosen. */
@Composable
private fun MethodPicker() {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(Modifier.fillMaxWidth().height(22.dp).clip(shape).background(colors.surface)) {
        Box(Modifier.weight(1f).fillMaxSize().background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
            MockText(mobileMethod.resolve(), size = 9.sp, color = colors.onSecondaryContainer)
        }
        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            MockText(emailMethod.resolve(), size = 9.sp, weight = FontWeight.Normal)
        }
    }
}

@Composable
private fun NoticeSection(text: String) {
    MockText(text, Modifier.padding(start = 4.dp, top = 2.dp), size = 9.sp, weight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun NoticeCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp),
        content = content,
    )
}

@Composable
private fun NoticeSwitch(label: String, on: () -> Float, target: String? = null) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        MockText(label, Modifier.weight(1f), size = 10.sp)
        MockSwitch(on, if (target != null) Modifier.tapTarget(target) else Modifier)
    }
}

/** A bulletin rule: its name, and the chevron that opens it. */
@Composable
private fun RuleRow(name: String) {
    Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically) {
        MockText(name, Modifier.weight(1f), size = 10.sp)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
    }
}
