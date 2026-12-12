package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.navigation.icon

// The pieces 4.2.0's pen pal demos share: the two students, a dialog as TigerDuckDialog draws one,
// the pairing code's sheet, a phone's bottom bar, a settings page, and the class table's settings
// with Class tables and Export class table at the top.

/** The student whose pairing code is read, the pen pal the demos show. */
internal val penPalMei = WhatsNewText(en = "Mei Lin", zhHant = "林小美")

/** The student who reads it. */
internal val penPalJay = WhatsNewText(en = "Jay Chen", zhHant = "陳志杰")

/** A dialog's button: its label, the tap target it is, and whether it confirms (filled) or not (outlined). */
internal class MockDialogButton(val label: String, val target: String? = null, val confirms: Boolean = false)

/**
 * A dialog as TigerDuckDialog draws it, over a scrim on the whole screen and shown by [shown]
 * (0 to 1): [title] and [message] centered, [field] under them, then the buttons stacked, the
 * confirming one on top. A button shows it's pressed by [pressed] of its target.
 */
@Composable
internal fun MockDialog(
    shown: () -> Float,
    title: String,
    message: String? = null,
    buttons: List<MockDialogButton>,
    pressed: (String) -> Float = { 0f },
    field: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shown() }.background(colors.scrim.copy(alpha = 0.32f)).padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = 0.9f + 0.1f * shown()
                    scaleY = scaleX
                }
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceContainerHigh)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            DialogText(title, size = 10.sp, weight = FontWeight.Bold, color = colors.onSurface)
            if (message != null) DialogText(message, size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
            field?.invoke()
            Spacer(Modifier.height(1.dp))
            buttons.sortedByDescending { it.confirms }.forEach { DialogButton(it, pressed) }
        }
    }
}

/** A dialog's title or message, centered, on two lines at most, its size kept at any font scale as [MockText]'s. */
@Composable
private fun DialogText(text: String, size: TextUnit, weight: FontWeight, color: Color) {
    val fontSize = with(LocalDensity.current) { size.value.dp.toSp() }
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontSize = fontSize,
        lineHeight = fontSize * 1.3f,
        fontWeight = weight,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun DialogButton(button: MockDialogButton, pressed: (String) -> Float) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val press = colors.onSurface
    val target = button.target
    Box(
        Modifier
            .fillMaxWidth()
            .height(17.dp)
            .then(if (target != null) Modifier.tapTarget(target) else Modifier)
            .clip(shape)
            .then(if (button.confirms) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outline, shape))
            .drawBehind { if (target != null) drawRect(press.copy(alpha = 0.16f * pressed(target))) },
        contentAlignment = Alignment.Center,
    ) {
        MockText(button.label, size = 8.sp, weight = FontWeight.SemiBold, color = if (button.confirms) colors.onPrimary else colors.primary)
    }
}

/**
 * A one-line field in a dialog, labeled [label], holding [value] or showing [placeholder] greyed;
 * [typed], when given, takes the value's place as [typing] goes from 0 to 1.
 */
@Composable
internal fun MockDialogField(
    label: String,
    value: String?,
    placeholder: String? = null,
    typed: String? = null,
    typing: () -> Float = { 0f },
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        MockText(label, Modifier.padding(start = 8.dp), size = 6.5.sp, weight = FontWeight.Normal, color = colors.primary)
        Box(
            Modifier.fillMaxWidth().height(17.dp).drawBehind { fieldOutline(colors.primary, 1.dp.toPx()) }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            MockText(
                value ?: placeholder.orEmpty(),
                Modifier.graphicsLayer { alpha = if (typed != null) 1f - typing() else 1f },
                size = 8.sp,
                weight = FontWeight.Normal,
                color = if (value != null) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.7f),
            )
            if (typed != null) MockText(typed, Modifier.graphicsLayer { alpha = typing() }, size = 8.sp, weight = FontWeight.Normal)
        }
    }
}

/**
 * The pairing code's sheet, filling what it's drawn in: Scan at the start, Share class table and
 * Done along its top, the QR code with the app's icon in its center over its owner's name and
 * student ID, and the time left. [qr] is the code's side, [titleSize] the title's, smaller on a narrow phone.
 */
@Composable
internal fun MockPairingCodeSheet(owner: String, qr: Dp, modifier: Modifier = Modifier, titleSize: TextUnit = 10.sp) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().background(colors.surfaceContainerLow).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
            MockText(stringResource(R.string.class_table_share), Modifier.weight(1f), size = titleSize, weight = FontWeight.Bold)
            MockText(stringResource(R.string.action_done), Modifier.tapTarget("code done"), size = 8.sp, color = colors.primary)
        }
        Spacer(Modifier.height(2.dp))
        MockPairingQr(qr)
        MockText(owner, size = 9.sp, weight = FontWeight.SemiBold)
        Box(Modifier.width(qr * 0.6f)) { TextLine(1f, height = 4.dp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Schedule, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(9.dp))
            Spacer(Modifier.width(3.dp))
            MockText("4:52", size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        }
    }
}

/** A pairing code, [side] square: a QR code with the app's icon on a white backing in its center. */
@Composable
internal fun MockPairingQr(side: Dp, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        MockQr(side, Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(side / 12)), seed = PAIRING_SEED)
        Box(
            Modifier
                .size(side * 0.24f)
                .clip(RoundedCornerShape(side * 0.06f))
                .background(Color.White)
                .padding(side * 0.03f)
                .clip(RoundedCornerShape(side * 0.05f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/** A pairing code's look: another code than the share code's. */
private const val PAIRING_SEED = 0x68E31DA4

/**
 * A phone's bottom bar: Home, Class table, Mail and More, each a tap target named `tab <id>` when it
 * [marksTargets]: one bar of a phone's stacked scenes marks them, as one id marks one place.
 * [selected] is the tab shown.
 */
@Composable
internal fun MockTabBar(selected: AppFeature, modifier: Modifier = Modifier, marksTargets: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(34.dp).background(colors.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
        listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.SCHOOL_MAIL, AppFeature.MORE).forEach { feature ->
            val on = feature == selected
            val target = if (marksTargets) Modifier.tapTarget("tab ${feature.id}") else Modifier
            Column(Modifier.weight(1f).then(target), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (on) colors.secondaryContainer else colors.surfaceContainer)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Icon(feature.icon, contentDescription = null, tint = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
                }
                MockText(stringResource(feature.shortDisplayNameRes), size = 6.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * A settings page: the back arrow, tap target [back] when given, and [title], over what [content]
 * lists. Pages a demo stacks each name their own back, as one id marks one place.
 */
@Composable
internal fun MockSettingsPage(
    title: String,
    modifier: Modifier = Modifier,
    back: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                modifier = Modifier.size(14.dp).then(if (back != null) Modifier.tapTarget(back) else Modifier),
            )
            Spacer(Modifier.width(6.dp))
            MockText(title, size = 12.sp, weight = FontWeight.Bold)
        }
        content()
    }
}

/** A card of settings rows, as the app's ContentCard holds them. */
@Composable
internal fun MockSettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface), content = content)
}

/** A row that opens a page: [label] and a chevron, lit by [pressed], tap target [target]. */
@Composable
internal fun MockLinkRow(label: String, target: String, pressed: () -> Float = { 0f }) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .tapTarget(target)
            .drawBehind { drawRect(colors.primary.copy(alpha = 0.16f * pressed())) }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MockText(label, Modifier.weight(1f), size = 9.sp)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
    }
}

/**
 * The class table's settings, as its page lists them: Class tables (target `list`) and Export
 * class table (target `export`) at the top, lit by [pressed] of their target, then the page's
 * switches, as grey lines.
 */
@Composable
internal fun MockClassTableSettings(modifier: Modifier = Modifier, pressed: (String) -> Float = { 0f }) {
    MockSettingsPage(stringResource(R.string.feature_class_table), modifier, back = "settings back") {
        MockSettingsCard {
            MockLinkRow(stringResource(R.string.class_table_list_title), "list") { pressed("list") }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            MockLinkRow(stringResource(R.string.class_table_export), "export") { pressed("export") }
        }
        Spacer(Modifier.height(4.dp))
        MockSettingsCard {
            repeat(4) { index ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TextLine(0.55f, height = 5.dp) }
                    MockSwitch(on = { if (index % 2 == 0) 1f else 0f })
                }
            }
        }
    }
}
