package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.screen.mail.MailOrange

/**
 * "Flag your mail": a message's long-press menu, and its ⋮ menu once open, has Flag after Mark
 * as read; a flagged message shows an orange flag beside its date in the list.
 */
internal fun mailFlagPage() = WhatsNewPage.Feature(
    id = "mail-flag",
    visual = WhatsNewVisual.Custom { animate -> MailFlagDemo(animate) },
    title = WhatsNewText(
        en = "Flag your mail",
        zhHant = "信件可以加上旗標",
    ),
    body = WhatsNewText(
        en = "Long-press a message, or open it and tap ⋮ at the top right, then choose Flag. Flagged mail shows an orange flag in the list. Choose Unflag to take it off.",
        zhHant = "長按信件，或打開信件點右上角的 ⋮，選「加上旗標」。加上旗標的信件會在列表上顯示橘色旗標，選「移除旗標」就能取消。",
    ),
)

private val flagDemoDescription = WhatsNewText(
    en = "Demo: in School Mail, a long press on a message opens its menu, with Mark as read, Flag, Move to and Delete. Flag closes the menu, and an orange flag shows on the message beside its date.",
    zhHant = "示範：在信箱長按一封信，打開選單：標示為已讀、加上旗標、移動到、刪除。點「加上旗標」後選單關閉，這封信的日期旁出現橘色旗標。",
)
private val longPressCaption = WhatsNewText(en = "Long-press a message", zhHant = "長按信件")
private val flaggedCaption = WhatsNewText(en = "Flagged, in orange", zhHant = "加上橘色旗標")

/** The list's messages: sender, date, and whether it is still unread. */
private class MockMail(val sender: WhatsNewText, val date: WhatsNewText, val unread: Boolean)

private val mails = listOf(
    MockMail(WhatsNewText(en = "Academic Affairs", zhHant = "教務處"), WhatsNewText(en = "10:24", zhHant = "10:24"), unread = true),
    MockMail(WhatsNewText(en = "Guitar Club", zhHant = "吉他社"), WhatsNewText(en = "09:15", zhHant = "09:15"), unread = true),
    MockMail(WhatsNewText(en = "Library", zhHant = "圖書館"), WhatsNewText(en = "Yesterday", zhHant = "昨天"), unread = false),
    MockMail(WhatsNewText(en = "Moodle", zhHant = "Moodle"), WhatsNewText(en = "12/7", zhHant = "12/7"), unread = false),
)

/** The message the demo flags, the second. */
private const val FLAGGED = 1

private const val FLAG_LOOP_MILLIS = 5_000

// The steps, as parts of the loop: the long press, the menu, Flag, the flag, and back.
private const val PRESS_FROM = 0.10f
private const val MENU_OPEN = 0.30f
private const val FLAG_TAPPED = 0.56f
private const val FLAG_SHOWN = 0.64f
private const val RESET = 0.94f

/** A pop that overshoots a little before it settles, as the flag lands. */
private val Pop = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

private val HeaderHeight = 30.dp
private val CardHeight = 44.dp
private val CardGap = 5.dp
private val ListPadding = 8.dp

@Composable
private fun MailFlagDemo(animate: Boolean) {
    // Still: the list with the second message flagged.
    val clock = demoClock(animate, FLAG_LOOP_MILLIS, still = 0.8f)
    val t = { clock.value }
    val menu = { window(t(), MENU_OPEN, FLAG_TAPPED + 0.01f, fade = 0.03f) }
    val held = { span(t(), PRESS_FROM, MENU_OPEN) * (1f - span(t(), MENU_OPEN, MENU_OPEN + 0.04f)) }
    val flag = { span(t(), FLAG_TAPPED + 0.01f, FLAG_SHOWN, Pop) * (1f - span(t(), RESET, 0.99f)) }
    Column(Modifier.demoDescription(flagDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        MockScreen {
            MailList(held = held, flag = flag)
            MailRowMenu(shown = menu, pressed = { window(t(), FLAG_TAPPED - 0.03f, FLAG_TAPPED + 0.01f) })
            // A long press on the second message, then Flag.
            Fingertip("message", shown = { window(t(), 0.04f, MENU_OPEN + 0.04f) }, press = held)
            Fingertip("flag", shown = { window(t(), MENU_OPEN + 0.08f, FLAG_TAPPED + 0.02f) }, press = { span(t(), FLAG_TAPPED - 0.04f, FLAG_TAPPED) })
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(longPressCaption.resolve(), alpha = { window(t(), 0f, FLAG_TAPPED) })
            DemoCaption(flaggedCaption.resolve(), alpha = { window(t(), FLAG_TAPPED, 0.99f) })
        }
    }
}

/** School Mail's list: its title over the messages' cards, the second pressed by [held] and flagged by [flag]. */
@Composable
private fun MailList(held: () -> Float, flag: () -> Float) {
    Column(Modifier.fillMaxSize().padding(horizontal = ListPadding)) {
        Box(Modifier.fillMaxWidth().height(HeaderHeight).padding(top = 8.dp)) {
            MockText(stringResource(R.string.feature_school_mail), size = 15.sp, weight = FontWeight.Bold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(CardGap)) {
            mails.forEachIndexed { index, mail ->
                MailCard(
                    mail,
                    held = if (index == FLAGGED) held else { { 0f } },
                    flag = if (index == FLAGGED) flag else null,
                    modifier = if (index == FLAGGED) Modifier.tapTarget("message") else Modifier,
                )
            }
        }
    }
}

/**
 * A message's card as the list draws it: the unread dot and the sender, the flag and the date on
 * the right, then lines for the subject and the preview. [held] darkens and presses it a little.
 */
@Composable
private fun MailCard(mail: MockMail, held: () -> Float, flag: (() -> Float)?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val press = colors.onSurface
    Column(
        modifier
            .fillMaxWidth()
            .height(CardHeight)
            .graphicsLayer {
                val s = 1f - 0.03f * held()
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .drawBehind { drawRect(press.copy(alpha = 0.08f * held())) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (mail.unread) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(colors.primary))
                Spacer(Modifier.width(4.dp))
            }
            MockText(
                mail.sender.resolve(),
                Modifier.weight(1f),
                size = 9.sp,
                weight = if (mail.unread) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (flag != null) {
                Icon(
                    Icons.Filled.Flag,
                    contentDescription = null,
                    tint = MailOrange,
                    modifier = Modifier
                        .size(10.dp)
                        .graphicsLayer {
                            val f = flag()
                            alpha = f.coerceIn(0f, 1f)
                            scaleX = f
                            scaleY = f
                        },
                )
                Spacer(Modifier.width(3.dp))
            }
            MockText(mail.date.resolve(), size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        }
        TextLine(0.7f, height = 5.dp, strong = mail.unread)
        TextLine(0.9f, height = 4.dp)
    }
}

/**
 * The message's long-press menu, as the list's: Mark as read, Flag, Move to, then Delete in red
 * after a divider. Open by [shown] (0 to 1) under the second message; Flag lit by [pressed].
 */
@Composable
private fun MailRowMenu(shown: () -> Float, pressed: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val top = HeaderHeight + (CardHeight + CardGap) * (FLAGGED + 1)
    Box(Modifier.fillMaxSize().padding(end = ListPadding + 6.dp), contentAlignment = Alignment.TopEnd) {
        Column(
            Modifier
                .offset(y = top)
                .graphicsLayer {
                    alpha = shown()
                    scaleX = 0.85f + 0.15f * shown()
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(1f, 0f)
                }
                .width(116.dp)
                .shadow(4.dp, shape)
                .clip(shape)
                .background(colors.surfaceContainer)
                .padding(vertical = 4.dp),
        ) {
            MenuText(stringResource(R.string.school_mail_mark_read))
            MenuText(stringResource(R.string.school_mail_flag), Modifier.tapTarget("flag"), pressed)
            MenuText(stringResource(R.string.school_mail_move_to))
            HorizontalDivider(Modifier.padding(vertical = 2.dp), color = colors.outlineVariant)
            MenuText(stringResource(R.string.school_mail_delete), danger = true)
        }
    }
}

@Composable
private fun MenuText(text: String, modifier: Modifier = Modifier, pressed: () -> Float = { 0f }, danger: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val highlight = colors.onSurface
    Box(
        modifier
            .fillMaxWidth()
            .height(19.dp)
            .drawBehind { drawRect(highlight.copy(alpha = 0.12f * pressed())) }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        MockText(text, size = 9.sp, weight = FontWeight.Normal, color = if (danger) colors.error else colors.onSurface)
    }
}
