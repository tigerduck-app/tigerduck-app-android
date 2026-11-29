package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.ui.screen.informationsystem.displayNameRes
import kotlin.math.ceil

/**
 * "Every school service, signed in": Information System lists the student portal's services and
 * searches them in Chinese or English, and a service opens in TigerDuck's browser signed in with
 * the school account, a site's own sign-in form filled with it.
 */
internal fun informationSystemPage() = WhatsNewPage.Feature(
    id = "information-system",
    visual = WhatsNewVisual.Custom { animate -> InformationSystemDemo(animate) },
    title = WhatsNewText(
        en = "Every school service, signed in",
        zhHant = "學校服務，一點就登入",
    ),
    body = WhatsNewText(
        en = "Open Information System from More for the school's services, and search them in Chinese or English. A service opens in TigerDuck's browser already signed in with your school account, and a site with its own sign-in form gets your account filled in.",
        zhHant = "從「更多」打開資訊系統，就能找到學校的各項服務，用中文或英文都能搜尋。點開的服務會在 TigerDuck 瀏覽器中以你的學校帳號直接登入；有自己登入表單的網站，也會幫你填好帳號。",
    ),
)

/** A service the demo's Information System lists, named as the portal's Chinese and English pages name it. */
internal class InfoSystemDemoLink(val category: PortalCategory, val name: WhatsNewText, val url: String)

/** The services the demo lists: the iPhone demo account's. A test runs the app's search over them. */
internal val infoSystemDemoLinks = listOf(
    InfoSystemDemoLink(PortalCategory.CURRICULUM, WhatsNewText(en = "Course Selection", zhHant = "選課系統"), "https://courseselection.ntust.edu.tw/"),
    InfoSystemDemoLink(PortalCategory.CURRICULUM, WhatsNewText(en = "Course Search", zhHant = "課程查詢"), "https://querycourse.ntust.edu.tw/querycourse/"),
    InfoSystemDemoLink(PortalCategory.PERSON_INFO, WhatsNewText(en = "Student Information System", zhHant = "學生資訊系統"), "https://stuinfosys.ntust.edu.tw/"),
    InfoSystemDemoLink(PortalCategory.PERSON_INFO, WhatsNewText(en = "Grade History", zhHant = "歷年成績查詢"), "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/"),
    InfoSystemDemoLink(
        PortalCategory.CAMPUS_LIFE,
        WhatsNewText(en = "Classroom Booking", zhHant = "教室借用查詢"),
        "https://cour01.ntust.edu.tw/classroom_user/classroom_usecondition.aspx",
    ),
    InfoSystemDemoLink(PortalCategory.CAMPUS_LIFE, WhatsNewText(en = "School Mail", zhHant = "學校信箱"), "https://mail.ntust.edu.tw/"),
)

/** What the demo types in the search, and the one service it finds and opens. */
internal val infoSystemDemoQuery = WhatsNewText(en = "grade", zhHant = "成績")
internal val infoSystemDemoHit = infoSystemDemoLinks[3]

internal val infoSystemDemoDescription = WhatsNewText(
    en = "Demo: from More, Information System opens. Typing \"grade\" in its search finds Grade History, which opens in TigerDuck's browser already signed in: its address sheet says Signed in.",
    zhHant = "示範：從「更多」打開資訊系統，在搜尋欄輸入「成績」，找到「歷年成績查詢」；點開後直接在 TigerDuck 瀏覽器中以登入的狀態開啟，網址資訊顯示「已登入」。",
)

private val searchCaption = WhatsNewText(en = "Search in Chinese or English", zhHant = "中英文都能搜尋")
private val signedInCaption = WhatsNewText(en = "Opens signed in", zhHant = "直接登入")

private const val INFO_SYSTEM_MILLIS = 9_000

// The feature's steps, as parts of it: the search field tapped and typed in, the result tapped,
// the browser in and its page loaded, then its address tapped and the sheet up.
private const val SEARCH_TAP = 0.10f
private const val TYPED_FROM = 0.14f
private const val TYPED_TO = 0.24f
private const val RESULT_TAP = 0.36f
private const val BROWSER_IN = 0.41f
private const val LOADED = 0.52f
private const val ADDRESS_TAP = 0.63f
private const val SHEET_UP = 0.69f

@Composable
private fun InformationSystemDemo(animate: Boolean) {
    PathDemo(
        description = infoSystemDemoDescription.resolve(),
        animate = animate,
        featureMillis = INFO_SYSTEM_MILLIS,
        start = PathStart.MoreCard(AppFeature.INFORMATION_SYSTEM),
        stops = emptyList(),
        // Still: the browser, its address sheet saying it is signed in.
        featureStill = 0.86f,
        below = { t ->
            DemoCaption(searchCaption.resolve(), alpha = { window(t(), 0f, RESULT_TAP + 0.02f, fade = 0.03f) })
            DemoCaption(signedInCaption.resolve(), alpha = { window(t(), BROWSER_IN, 1f, fade = 0.03f) })
        },
    ) { t -> InformationSystemScene(t) }
}

/** The list searched, then the browser on the result, through [t] (0 to 1). */
@Composable
private fun InformationSystemScene(t: () -> Float) {
    val query = infoSystemDemoQuery.resolve()
    // The query as typed so far, a character at a time: it changes a few times, not every frame.
    val typed by remember(t, query) {
        derivedStateOf { query.take(ceil(span(t(), TYPED_FROM, TYPED_TO, LinearEasing) * query.length).toInt()) }
    }
    Box(Modifier.fillMaxSize()) {
        InformationSystemList(
            typed = { typed },
            focused = { span(t(), SEARCH_TAP, SEARCH_TAP + 0.02f) },
            tapped = { window(t(), RESULT_TAP - 0.02f, BROWSER_IN + 0.02f) },
        )
        InfoSystemDemoBrowser(
            infoSystemDemoHit,
            Modifier.graphicsLayer { translationX = (1f - span(t(), BROWSER_IN - 0.04f, BROWSER_IN)) * size.width },
            loading = { span(t(), BROWSER_IN, LOADED, LinearEasing) },
            sheet = { span(t(), ADDRESS_TAP + 0.01f, SHEET_UP) },
            signedIn = { window(t(), SHEET_UP + 0.04f, 0.99f, fade = 0.04f) },
        )
        // The search field, the result, then the browser's address.
        Fingertip("search", shown = { window(t(), 0.03f, SEARCH_TAP + 0.03f) }, press = { span(t(), SEARCH_TAP - 0.03f, SEARCH_TAP) })
        Fingertip("result", shown = { window(t(), RESULT_TAP - 0.08f, RESULT_TAP + 0.03f) }, press = { span(t(), RESULT_TAP - 0.03f, RESULT_TAP) })
        Fingertip("address", shown = { window(t(), ADDRESS_TAP - 0.08f, ADDRESS_TAP + 0.03f) }, press = { span(t(), ADDRESS_TAP - 0.03f, ADDRESS_TAP) })
    }
}

/**
 * Information System, as its screen is: the title, the search field, the category chips, and the
 * services under their categories; once something is [typed], what the query finds, whose row
 * [tapped] lights.
 */
@Composable
private fun InformationSystemList(typed: () -> String, focused: () -> Float, tapped: () -> Float) {
    // The list follows the field at its first keystroke, as the screen's own does.
    val searching by remember(typed) { derivedStateOf { typed().isNotEmpty() } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.height(30.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            MockText(stringResource(R.string.feature_information_system), size = 15.sp, weight = FontWeight.Bold)
        }
        SearchField(typed, focused)
        CategoryChips()
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            if (searching) LinkList(listOf(infoSystemDemoHit), target = "result", lit = tapped) else LinkList(infoSystemDemoLinks)
        }
    }
}

/** The search field: its prompt, or what's [typed]; outlined in the accent, with a caret, once [focused]. */
@Composable
private fun SearchField(typed: () -> String, focused: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val text = typed()
    Row(
        Modifier
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .fillMaxWidth()
            .height(26.dp)
            .tapTarget("search")
            .drawBehind {
                val stroke = (1f + focused() * 0.5f).dp.toPx()
                drawRoundRect(
                    lerp(colors.outline, colors.primary, focused()),
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    style = Stroke(stroke),
                )
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        if (text.isEmpty()) {
            Caret(focused)
            MockText(stringResource(R.string.information_system_search_prompt), size = 10.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        } else {
            MockText(text, size = 10.sp, weight = FontWeight.Normal)
            Caret(focused)
        }
    }
}

@Composable
private fun Caret(shown: () -> Float) {
    Box(
        Modifier
            .padding(horizontal = 1.dp)
            .width(1.dp)
            .height(12.dp)
            .graphicsLayer { alpha = shown() }
            .background(MaterialTheme.colorScheme.primary),
    )
}

/** All services, picked, then the first categories, running off the screen's edge as the real row scrolls. */
@Composable
private fun CategoryChips() {
    Row(
        Modifier
            .fillMaxWidth()
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Chip(stringResource(R.string.information_system_all_services), selected = true)
        PortalCategory.entries.take(3).forEach { Chip(stringResource(it.displayNameRes), selected = false) }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .clip(shape)
            .then(if (selected) Modifier.background(colors.secondaryContainer) else Modifier.border(1.dp, colors.outlineVariant, shape))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        MockText(label, size = 8.sp, color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
    }
}

/** [links] under their categories' names, each a row that opens it; the [target] ones lit by [lit]. */
@Composable
private fun LinkList(links: List<InfoSystemDemoLink>, target: String? = null, lit: () -> Float = { 0f }) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        links.groupBy { it.category }.forEach { (category, inCategory) ->
            Box(Modifier.height(16.dp), contentAlignment = Alignment.BottomStart) {
                MockText(stringResource(category.displayNameRes), size = 8.sp, color = colors.outline)
            }
            inCategory.forEach { link ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.surfaceVariant)
                        .drawBehind { drawRect(colors.primary.copy(alpha = 0.16f * lit())) }
                        .then(if (target != null) Modifier.tapTarget(target) else Modifier)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MockText(link.name.resolve(), Modifier.weight(1f), size = 10.sp)
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = colors.outline, modifier = Modifier.size(10.dp))
                }
            }
        }
    }
}
