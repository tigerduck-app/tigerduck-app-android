package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R

/**
 * "Share and export": the class table's Share class table shows the pen pal pairing code, and the
 * share code it showed before is Export class table, at the top of the class table's settings.
 */
internal fun shareAndExportPage() = WhatsNewPage.Feature(
    id = "share-and-export",
    visual = WhatsNewVisual.Custom { animate -> ShareExportDemo(animate) },
    title = WhatsNewText(en = "Share and export", zhHant = "分享與匯出課表"),
    body = WhatsNewText(
        en = "Share class table now shows your pen pal QR code. The share code moved to Export class table in class table settings.",
        zhHant = "「分享課表」改成顯示筆友 QR Code，原本的分享碼移到課表設定的「匯出課表」。",
    ),
)

private val shareExportDemoDescription = WhatsNewText(
    en = "Demo: More actions on the class table, then Share class table, shows your pen pal QR code. Then More actions, Settings, and Export class table at the top of the class table's settings shows the share code, with the semester and Compatible with TAT.",
    zhHant = "示範：在課表點「更多操作」、「分享課表」，顯示你的筆友 QR Code。接著點「更多操作」、「設定」，課表設定最上面的「匯出課表」會顯示分享碼，可以選學期、打開「相容於 TAT」。",
)
private val shareCaption = WhatsNewText(en = "Share class table: your pen pal QR code", zhHant = "分享課表：筆友 QR Code")
private val exportCaption = WhatsNewText(en = "Export class table: the share code", zhHant = "匯出課表：原本的分享碼")

private const val SHARE_EXPORT_LOOP_MILLIS = 13_000

/** [millis] into the loop, as a part of it. */
private fun at(millis: Int) = millis / SHARE_EXPORT_LOOP_MILLIS.toFloat()

// The steps: ⋮ and Share class table, the pairing code and Done; ⋮ and Settings, then Export class
// table and its share code.
private val SHARE_MENU = at(900)
private val SHARE_TAPPED = at(1_800)
private val CODE_DONE = at(4_600)
private val SETTINGS_MENU = at(5_600)
private val SETTINGS_TAPPED = at(6_400)
private val EXPORT_TAPPED = at(7_800)
private val RESET = at(12_200)

/** A sheet's or page's slide, as a part of the loop. */
private val SLIDE = at(360)

@Composable
private fun ShareExportDemo(animate: Boolean) {
    // Still: the share code up from Export class table.
    val clock = demoClock(animate, SHARE_EXPORT_LOOP_MILLIS, still = at(9_600))
    val t = { clock.value }
    Column(Modifier.demoDescription(shareExportDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        MockScreen { ShareExportScenes(t) }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(shareCaption.resolve(), alpha = { window(t(), 0f, CODE_DONE + SLIDE) })
            DemoCaption(exportCaption.resolve(), alpha = { window(t(), CODE_DONE + SLIDE, 0.99f) })
        }
    }
}

/** The class table and its ⋮, the pairing code over it, then the settings and the share code over them. */
@Composable
private fun BoxScope.ShareExportScenes(t: () -> Float) {
    val reset = { 1f - span(t(), RESET, 0.99f) }
    val code = { span(t(), SHARE_TAPPED + 0.01f, SHARE_TAPPED + 0.01f + SLIDE) * (1f - span(t(), CODE_DONE, CODE_DONE + SLIDE)) }
    val settings = { span(t(), SETTINGS_TAPPED + 0.01f, SETTINGS_TAPPED + 0.01f + SLIDE) * reset() }
    val export = { span(t(), EXPORT_TAPPED + 0.01f, EXPORT_TAPPED + 0.01f + SLIDE) * reset() }
    MockOwnClassTable(week = 12)
    MockClassTableMenu(
        shown = { window(t(), SHARE_MENU, SHARE_TAPPED + 0.01f) + window(t(), SETTINGS_MENU, SETTINGS_TAPPED + 0.01f) },
        pressed = { id ->
            when (id) {
                "share" -> window(t(), SHARE_TAPPED - 0.03f, SHARE_TAPPED + 0.01f)
                "settings" -> window(t(), SETTINGS_TAPPED - 0.03f, SETTINGS_TAPPED + 0.01f)
                else -> 0f
            }
        },
    )
    MockScrim(code)
    MockPairingCodeSheet(
        penPalJay.resolve(),
        qr = 104.dp,
        modifier = Modifier.padding(top = 20.dp).graphicsLayer { translationY = (1f - code()) * size.height },
    )
    MockClassTableSettings(
        Modifier.graphicsLayer { translationX = (1f - settings()) * size.width },
        pressed = { id -> if (id == "export") window(t(), EXPORT_TAPPED - 0.03f, EXPORT_TAPPED + 0.01f) else 0f },
    )
    MockScrim(export)
    ExportSheet(Modifier.padding(top = 20.dp).graphicsLayer { translationY = (1f - export()) * size.height })
    // ⋮, Share class table, Done; ⋮, Settings, Export class table.
    Fingertip("more", shown = { window(t(), at(300), SHARE_MENU + 0.01f) }, press = { span(t(), SHARE_MENU - 0.04f, SHARE_MENU) })
    Fingertip("share", shown = { window(t(), SHARE_MENU + 0.02f, SHARE_TAPPED + 0.01f) }, press = { span(t(), SHARE_TAPPED - 0.04f, SHARE_TAPPED) })
    Fingertip("code done", shown = { window(t(), CODE_DONE - 0.06f, CODE_DONE + 0.01f) }, press = { span(t(), CODE_DONE - 0.03f, CODE_DONE) })
    Fingertip("more", shown = { window(t(), SETTINGS_MENU - 0.05f, SETTINGS_MENU + 0.01f) }, press = { span(t(), SETTINGS_MENU - 0.04f, SETTINGS_MENU) })
    Fingertip("settings", shown = { window(t(), SETTINGS_MENU + 0.02f, SETTINGS_TAPPED + 0.01f) }, press = { span(t(), SETTINGS_TAPPED - 0.04f, SETTINGS_TAPPED) })
    Fingertip("export", shown = { window(t(), EXPORT_TAPPED - 0.06f, EXPORT_TAPPED + 0.01f) }, press = { span(t(), EXPORT_TAPPED - 0.03f, EXPORT_TAPPED) })
}

/**
 * The share sheet Export class table opens, titled so: Scan, the title and Done along its top, the
 * share code, the semester it carries and Compatible with TAT.
 */
@Composable
private fun ExportSheet(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxSize()
            .background(colors.surfaceContainerLow, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
            MockText(stringResource(R.string.class_table_export), Modifier.weight(1f), size = 10.sp, weight = FontWeight.Bold)
            MockText(stringResource(R.string.action_done), size = 8.sp, color = colors.primary)
        }
        MockQr(96.dp, Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MockText(stringResource(R.string.class_table_semester_picker_label), Modifier.weight(1f), size = 9.sp)
            MockText("115-1", size = 9.sp, color = colors.primary)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MockText(stringResource(R.string.class_table_share_tat_compatible), Modifier.weight(1f), size = 9.sp)
            MockSwitch(on = { 0f })
        }
    }
}
