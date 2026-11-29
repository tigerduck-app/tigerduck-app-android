package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.PageZoom

/**
 * "Mail, easier to read": a mail's ⋮ sets the text size for every mail, the mail runs edge to
 * edge, and a tap on an image in it opens the image.
 */
internal fun mailTextSizePage() = WhatsNewPage.Feature(
    id = "mail-text-size",
    visual = WhatsNewVisual.Custom { animate -> MailTextSizeDemo(animate) },
    title = WhatsNewText(
        en = "Mail, easier to read",
        zhHant = "信件更好讀",
    ),
    body = WhatsNewText(
        en = "Mail now fills the screen. Under More actions, at a mail's top right, make the text smaller or larger, from 50% to 200%, for every mail. Tap an image in a mail to preview it.",
        zhHant = "信件現在佔滿整個畫面。在信件右上角的「更多操作」裡，可以把文字縮小或放大，從 50% 到 200%，每封信都適用。點信件裡的圖片，就能預覽圖片。",
    ),
)

private val mailSizeDemoDescription = WhatsNewText(
    en = "Demo: in a School Mail message, More actions opens; Larger is tapped twice, and the mail's text behind the menu grows from 100% to 120%. Then the menu closes, and a tap on an image in the mail opens its preview.",
    zhHant = "示範：在校園信箱的一封信點「更多操作」，按兩次「放大」，選單後面的信件文字從 100% 放大到 120%；關掉選單後，點信裡的圖片，就會打開圖片預覽。",
)

private val mailSubject = WhatsNewText(en = "Club fair photos", zhHant = "社團博覽會照片")
private val mailOpening = WhatsNewText(
    en = "Hi all, thanks for coming to the club fair on Saturday! Here are a few photos from the day.",
    zhHant = "大家好，謝謝你們週六來參加社團博覽會！這是當天的幾張照片。",
)
private val mailClosing = WhatsNewText(en = "See you next time!", zhHant = "下次見！")

/** What the image viewer names a mail's inline picture: "image", with its kind's extension. */
private const val IMAGE_NAME = "image.jpg"

private const val MAIL_LOOP_MILLIS = 8_500

/** [millis] into the loop, as a part of it. */
private fun at(millis: Int) = millis / MAIL_LOOP_MILLIS.toFloat()

// The steps: ⋮ opens the menu, Larger twice, a tap beside the menu closes it, the picture opens;
// under the preview the size goes back to 100% for the next loop, and the preview goes.
private val MENU_TAP = at(1_000)
private val LARGER_TAPS = listOf(at(2_200), at(3_200))
private val CLOSE_TAP = at(4_700)
private val IMAGE_TAP = at(6_000)
private val SIZE_RESET = at(7_700)

/** Still: the menu open, the mail's text at 120% behind it. */
private val MAIL_STILL = at(4_000)

/** The mail's text size, in percent, at [t] through the demo's loop: 100%, a step up at each tap of Larger, and 100% again. */
internal fun mailDemoTextSize(t: Float): Int =
    if (t >= SIZE_RESET) PageZoom.DEFAULT else LARGER_TAPS.fold(PageZoom.DEFAULT) { size, tap -> if (t >= tap) PageZoom.zoomIn(size) else size }

@Composable
private fun MailTextSizeDemo(animate: Boolean) {
    val clock = demoClock(animate, MAIL_LOOP_MILLIS, still = MAIL_STILL)
    val t = { clock.value }
    // Laid out again at each step, as the mail is, not on every frame.
    val textSize by remember(clock) { derivedStateOf { mailDemoTextSize(clock.value) } }
    val menu = { span(t(), MENU_TAP, MENU_TAP + 0.03f) * (1f - span(t(), CLOSE_TAP, CLOSE_TAP + 0.03f)) }
    val preview = { span(t(), IMAGE_TAP, IMAGE_TAP + 0.04f) * (1f - span(t(), SIZE_RESET + 0.01f, SIZE_RESET + 0.05f)) }
    MockScreen(description = mailSizeDemoDescription.resolve()) {
        MailMessage(textSize)
        MailMenu(
            textSize,
            Modifier
                .align(Alignment.TopEnd)
                .graphicsLayer {
                    val open = menu()
                    alpha = open
                    scaleX = 0.85f + 0.15f * open
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(1f, 0f)
                },
        )
        ImagePreview(
            Modifier.graphicsLayer {
                alpha = preview()
                translationX = (1f - preview()) * size.width * 0.25f
            },
        )
        MailFingertips(t)
    }
}

/** ⋮, Larger twice, beside the menu to close it, then the picture. */
@Composable
private fun MailFingertips(t: () -> Float) {
    Fingertip("mail menu", shown = { window(t(), 0.02f, MENU_TAP + 0.02f) }, press = { span(t(), MENU_TAP - 0.04f, MENU_TAP) })
    // One finger for both taps of Larger, lifting between them.
    Fingertip(
        "larger",
        shown = { window(t(), MENU_TAP + 0.05f, LARGER_TAPS.last() + 0.05f) },
        press = { LARGER_TAPS.fold(0f) { pressed, tap -> pressed + span(t(), tap - 0.035f, tap) * (1f - span(t(), tap + 0.01f, tap + 0.04f)) } },
    )
    Fingertip(44.dp, 64.dp, shown = { window(t(), CLOSE_TAP - 0.06f, CLOSE_TAP + 0.03f) }, press = { span(t(), CLOSE_TAP - 0.035f, CLOSE_TAP) })
    Fingertip("mail image", shown = { window(t(), CLOSE_TAP + 0.05f, IMAGE_TAP + 0.03f) }, press = { span(t(), IMAGE_TAP - 0.035f, IMAGE_TAP) })
}

/** A School Mail message: its bar, its header, and its body edge to edge, the body's text at [textSize] percent. */
@Composable
private fun MailMessage(textSize: Int) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        MailBar()
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MockText(mailSubject.resolve(), size = 13.sp, weight = FontWeight.SemiBold)
            // The sender's name and address, and the date.
            TextLine(0.42f, height = 5.dp, strong = true)
            TextLine(0.55f, height = 4.dp)
            TextLine(0.3f, height = 4.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                MockText(stringResource(R.string.school_mail_to), size = 8.sp, color = colors.outline)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f)) { TextLine(0.4f, height = 4.dp) }
            }
        }
        // No card: the text is inset as the header is, and the page runs to the screen's edges.
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MailBodyText(mailOpening.resolve(), textSize)
            MockPhoto(Modifier.width(120.dp).aspectRatio(PHOTO_ASPECT).tapTarget("mail image"))
            MailBodyText(mailClosing.resolve(), textSize)
        }
    }
}

/** The message's bar: back, then Reply, Reply all, Forward and ⋮. */
@Composable
private fun MailBar() {
    Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon(Icons.AutoMirrored.Filled.ArrowBack)
        Spacer(Modifier.weight(1f))
        BarIcon(Icons.AutoMirrored.Filled.Reply)
        Spacer(Modifier.width(12.dp))
        BarIcon(Icons.AutoMirrored.Filled.ReplyAll)
        Spacer(Modifier.width(12.dp))
        BarIcon(Icons.AutoMirrored.Filled.Forward)
        Spacer(Modifier.width(12.dp))
        BarIcon(Icons.Filled.MoreVert, Modifier.tapTarget("mail menu"))
    }
}

@Composable
private fun BarIcon(icon: ImageVector, modifier: Modifier = Modifier) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.size(14.dp))
}

/** The body's text, [percent] of its size: wrapped as the page reflows it. It keeps the mock's size at any font scale. */
@Composable
private fun MailBodyText(text: String, percent: Int) {
    val fontSize = with(LocalDensity.current) { (BODY_TEXT_DP * percent / 100f).dp.toSp() }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontSize = fontSize,
        lineHeight = fontSize * 1.35f,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

private const val BODY_TEXT_DP = 10f
private const val PHOTO_ASPECT = 3f / 2f

/**
 * The message's ⋮, as the app's: the text size row at its top (smaller, the percentage, larger)
 * at [textSize], the views, mark unread, move and delete.
 */
@Composable
private fun MailMenu(textSize: Int, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .padding(top = 24.dp, end = 6.dp)
            .width(118.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(colors.surfaceContainer)
            .padding(vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.TextDecrease, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(14.dp))
            MockText(PageZoom.label(textSize, locale), size = 10.sp, weight = FontWeight.SemiBold, color = colors.primary)
            Icon(Icons.Filled.TextIncrease, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(14.dp).tapTarget("larger"))
        }
        HorizontalDivider()
        MenuRadio(stringResource(R.string.school_mail_view_formatted), selected = true)
        MenuRadio(stringResource(R.string.school_mail_view_plain), selected = false)
        MenuRadio(stringResource(R.string.school_mail_view_source), selected = false)
        HorizontalDivider()
        MenuLine(stringResource(R.string.school_mail_mark_unread))
        MenuLine(stringResource(R.string.school_mail_move_to))
        HorizontalDivider()
        MenuLine(stringResource(R.string.school_mail_delete), color = colors.error)
    }
}

@Composable
private fun MenuRadio(label: String, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val ring = if (selected) colors.primary else colors.onSurfaceVariant
    Row(Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).border(1.5.dp, ring, CircleShape).padding(2.5.dp)) {
            if (selected) Box(Modifier.fillMaxSize().clip(CircleShape).background(ring))
        }
        Spacer(Modifier.width(6.dp))
        MockText(label, size = 9.sp)
    }
}

@Composable
private fun MenuLine(label: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        MockText(label, size = 9.sp, color = color)
    }
}

/** The app's image viewer: the picture's name, Share and Open in another app over it, the picture on black. */
@Composable
private fun ImagePreview(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surface)) {
        Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            BarIcon(Icons.AutoMirrored.Filled.ArrowBack)
            Spacer(Modifier.width(8.dp))
            MockText(IMAGE_NAME, Modifier.weight(1f), size = 11.sp, weight = FontWeight.SemiBold)
            BarIcon(Icons.Filled.Share)
            Spacer(Modifier.width(12.dp))
            BarIcon(Icons.AutoMirrored.Filled.OpenInNew)
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            MockPhoto(Modifier.fillMaxWidth().aspectRatio(PHOTO_ASPECT))
        }
    }
}

/** A photo from the day, drawn: a sky, the sun, hills and a lawn. */
@Composable
private fun MockPhoto(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF7FB8F0), Color(0xFFDDEFFF))))
        drawCircle(Color(0xFFFFD36E), radius = h * 0.13f, center = Offset(w * 0.78f, h * 0.27f))
        drawPath(
            Path().apply { moveTo(0f, h * 0.72f); lineTo(w * 0.28f, h * 0.38f); lineTo(w * 0.6f, h * 0.72f); close() },
            Color(0xFF6B95C9),
        )
        drawPath(
            Path().apply { moveTo(w * 0.32f, h * 0.72f); lineTo(w * 0.66f, h * 0.46f); lineTo(w, h * 0.68f); lineTo(w, h * 0.72f); close() },
            Color(0xFF4F78AE),
        )
        drawRect(Color(0xFF79BF6E), topLeft = Offset(0f, h * 0.72f), size = Size(w, h * 0.28f))
    }
}
