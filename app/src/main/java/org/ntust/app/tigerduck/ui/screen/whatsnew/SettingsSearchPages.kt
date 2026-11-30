package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.ui.component.FlashHighlight
import org.ntust.app.tigerduck.ui.screen.settings.SettingsPlace
import org.ntust.app.tigerduck.ui.screen.settings.SettingsRow
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSearch
import org.ntust.app.tigerduck.ui.screen.settings.SettingsState
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSection
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * "Find any setting": Settings in sections and pages, searched by pulling down under its title,
 * each result read as where its setting is; and each page's ⋮ menu with that page's settings.
 */
internal fun settingsSearchPage() = WhatsNewPage.Feature(
    id = "settings-search",
    visual = WhatsNewVisual.Custom { animate -> SettingsSearchDemo(animate) },
    title = WhatsNewText(
        en = "Find any setting",
        zhHant = "設定一搜就找到",
    ),
    body = WhatsNewText(
        en = "Settings is now sorted into sections and pages. Pull down under its title to search.\nEach page's More actions menu (⋮) at the top right also has that page's settings.",
        zhHant = "設定現在依區塊和頁面整理好了，在設定的標題下往下拉就能搜尋。\n每一頁右上角的「更多操作」選單（⋮）也放了該頁的設定。",
    ),
)

/**
 * What the demo types in Settings' search: it finds [SettingsRow.DISPLAY_SIZE] alone, in either
 * language, as a test checks.
 */
internal val settingsSearchDemoQuery = WhatsNewText(en = "text size", zhHant = "文字大小")

internal val settingsSearchDemoDescription = WhatsNewText(
    en = "Demo: from More, Settings opens. Pulling down under its title shows the search field, and typing \"text size\" finds Appearance › Display and text size. A tap on it goes back to Appearance, where Display and text size opens.",
    zhHant = "示範：從「更多」打開設定，在標題下往下拉出現搜尋欄，輸入「文字大小」找到「外觀 › 顯示與文字大小」；點一下回到「外觀」，再點開「顯示與文字大小」。",
)

private val pullCaption = WhatsNewText(en = "Pull down to search", zhHant = "往下拉就能搜尋")

internal const val SETTINGS_SEARCH_MILLIS = 10_000

// The feature's steps, as parts of it: the pull that opens the search, the field tapped and typed
// in, the result tapped, which clears the search and scrolls to Appearance, the row it found
// flashed twice, as the app flashes it, then that row tapped and its page in.
private const val PULL_FROM = 0.05f
private const val PULL_TO = 0.15f
private const val FIELD_TAP = 0.24f
private const val TYPED_FROM = 0.27f
private const val TYPED_TO = 0.37f
private const val RESULT_TAP = 0.50f
internal const val SETTINGS_SEARCH_SCROLLED = 0.60f
private const val FLASHED = SETTINGS_SEARCH_SCROLLED + FlashHighlight.MILLIS.toFloat() / SETTINGS_SEARCH_MILLIS
private const val ROW_TAP = 0.78f
private const val PAGE_IN = 0.84f

/** When the finger comes down on the row the search found, once its flash is over. */
internal const val SETTINGS_SEARCH_ROW_PRESS = ROW_TAP - 0.03f

/** What the demo's search lists for [query]: the real search's results, its titles read through [label]. */
internal fun settingsSearchDemoResults(query: String, label: (Int) -> String): List<String> =
    SettingsSearch.results(query, SettingsState(), label).map { it.text }

/**
 * The app's strings as the demo's Settings reads them: in the What's New [language], the one its
 * query is typed in, not the app's. The app's own words for Display and text size hold neither
 * query's in most of the languages it ships (Japanese reads 表示サイズと文字サイズ), so its own Settings
 * would find nothing to tap; read in the page's language, it finds the row its copy names.
 */
internal fun settingsSearchDemoLabels(context: Context, language: WhatsNewLanguage): (Int) -> String =
    AppLanguageManager.localizedContext(context, language.appLanguage)::getString

/** [settingsSearchDemoLabels] in the flow's language, made again only when it or the configuration changes. */
@Composable
private fun rememberSettingsSearchDemoLabels(): (Int) -> String {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val language = LocalWhatsNewLanguage.current
    return remember(context, configuration, language) { settingsSearchDemoLabels(context, language) }
}

/** How lit the found row's flash is at [t]: the app's two pulses, from the scroll's end. */
internal fun settingsSearchDemoFlash(t: Float): Float =
    FlashHighlight.pulse(span(t, SETTINGS_SEARCH_SCROLLED, FLASHED, LinearEasing))

// Settings' root, in fixed heights, so the scroll to Appearance lands the same whatever the fonts.
private val TitleHeight = 28.dp
private val SectionTitleHeight = 18.dp
private val RowHeight = 22.dp
private val SectionGap = 10.dp
private val CardGap = 4.dp
private val SearchDrawerHeight = 32.dp

/** From the list's top to Appearance's title, with the search open, less a little room above it. */
private val ToAppearance = TitleHeight + SearchDrawerHeight + SectionTitleHeight + CardGap + RowHeight * 3 + SectionGap - 4.dp

@Composable
private fun SettingsSearchDemo(animate: Boolean) {
    PathDemo(
        description = settingsSearchDemoDescription.resolve(),
        animate = animate,
        featureMillis = SETTINGS_SEARCH_MILLIS,
        start = PathStart.SettingsGear,
        stops = emptyList(),
        // Still: the result, under what was typed, before the finger comes to it.
        featureStill = 0.40f,
        below = { t -> DemoCaption(pullCaption.resolve(), alpha = { window(t(), 0f, RESULT_TAP + 0.02f, fade = 0.03f) }) },
    ) { t -> SettingsSearchScene(t) }
}

/** Settings searched, then Appearance and Display and text size, through [t] (0 to 1). */
@Composable
private fun SettingsSearchScene(t: () -> Float) {
    val query = settingsSearchDemoQuery.resolve()
    val label = rememberSettingsSearchDemoLabels()
    // Typed a character at a time, and cleared by the result's tap.
    val typed by remember(t, query) {
        derivedStateOf {
            if (t() >= RESULT_TAP) "" else query.take(ceil(span(t(), TYPED_FROM, TYPED_TO, LinearEasing) * query.length).toInt())
        }
    }
    Box(Modifier.fillMaxSize()) {
        SettingsRoot(
            label = label,
            drawer = { span(t(), PULL_FROM, PULL_TO, LinearEasing) },
            typed = { typed },
            focused = { span(t(), FIELD_TAP, FIELD_TAP + 0.02f) * (1f - span(t(), RESULT_TAP, RESULT_TAP + 0.01f)) },
            scroll = { span(t(), RESULT_TAP + 0.02f, SETTINGS_SEARCH_SCROLLED) },
            resultLit = { window(t(), RESULT_TAP - 0.03f, RESULT_TAP + 0.01f, fade = 0.01f) },
            rowLit = { window(t(), ROW_TAP - 0.02f, PAGE_IN + 0.02f) },
            rowFlash = { settingsSearchDemoFlash(t()) },
        )
        SettingsSearchDemoDisplaySize(label, Modifier.graphicsLayer { translationX = (1f - span(t(), PAGE_IN - 0.04f, PAGE_IN)) * size.width })
        // Where the pull's finger is: it goes down with the field it pulls out.
        Box(Modifier.padding(start = 110.dp, top = 90.dp).graphicsLayer { translationY = span(t(), PULL_FROM, PULL_TO, LinearEasing) * 44.dp.toPx() }) {
            Box(Modifier.size(1.dp).tapTarget("pull"))
        }
        // Held down through the pull, then lifted.
        Fingertip("pull", shown = { window(t(), PULL_FROM - 0.03f, PULL_TO + 0.03f) }, press = { span(t(), PULL_FROM - 0.02f, PULL_FROM) })
        Fingertip("search", shown = { window(t(), FIELD_TAP - 0.06f, FIELD_TAP + 0.03f) }, press = { span(t(), FIELD_TAP - 0.03f, FIELD_TAP) })
        Fingertip("result", shown = { window(t(), RESULT_TAP - 0.08f, RESULT_TAP + 0.03f) }, press = { span(t(), RESULT_TAP - 0.03f, RESULT_TAP) })
        Fingertip("display size", shown = { window(t(), ROW_TAP - 0.08f, ROW_TAP + 0.03f) }, press = { span(t(), ROW_TAP - 0.03f, ROW_TAP) })
    }
}

/**
 * Settings' root, each string read through [label]: its title, the search drawer opened by
 * [drawer], then the sections while nothing is [typed], or what the search finds; scrolled by
 * [scroll] to Appearance, whose Display and text size row [rowFlash] flashes and [rowLit] lights.
 */
@Composable
private fun SettingsRoot(
    label: (Int) -> String,
    drawer: () -> Float,
    typed: () -> String,
    focused: () -> Float,
    scroll: () -> Float,
    resultLit: () -> Float,
    rowLit: () -> Float,
    rowFlash: () -> Float,
) {
    val searching by remember(typed) { derivedStateOf { typed().isNotEmpty() } }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow).clipToBounds()) {
        Column(
            Modifier
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .padding(horizontal = 12.dp)
                .graphicsLayer { translationY = -scroll() * ToAppearance.toPx() },
        ) {
            Box(Modifier.height(TitleHeight), contentAlignment = Alignment.CenterStart) {
                MockText(label(R.string.feature_settings), size = 15.sp, weight = FontWeight.Bold)
            }
            // As the app's drawer: as tall as it is open, the field sliding out from under the title.
            Box(
                Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val height = (placeable.height * drawer()).roundToInt()
                        layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
                    },
            ) {
                SearchField(label, typed, focused)
            }
            if (searching) FoundRows(label, resultLit) else Sections(label, rowLit, rowFlash)
        }
    }
}

/**
 * What the search finds, read as the app reads it: `Appearance › Display and text size`, the one
 * tapped, then the Text size on its page.
 */
@Composable
private fun FoundRows(label: (Int) -> String, lit: () -> Float) {
    val query = settingsSearchDemoQuery.resolve()
    val texts = remember(label, query) { settingsSearchDemoResults(query, label) }
    val accent = MaterialTheme.colorScheme.primary
    Card {
        texts.forEachIndexed { index, text ->
            val tapped = index == 0
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(RowHeight + 6.dp)
                    .then(if (tapped) Modifier.drawBehind { drawRect(accent.copy(alpha = 0.16f * lit())) }.tapTarget("result") else Modifier)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                MockText(text, size = 10.sp, weight = FontWeight.Normal)
            }
        }
    }
}

/**
 * Account, Appearance and Notifications, each row the catalog's; Appearance's Display and text size
 * flashed by [flash] and lit by [lit].
 */
@Composable
private fun Sections(label: (Int) -> String, lit: () -> Float, flash: () -> Float) {
    Column {
        Section(label, SettingsSection.ACCOUNT)
        Spacer(Modifier.height(SectionGap))
        Section(label, SettingsSection.APPEARANCE, lit, flash)
        Spacer(Modifier.height(SectionGap))
        Section(label, SettingsSection.NOTIFICATIONS)
    }
}

/** [section]'s title over its card of rows, as the catalog lists them. */
@Composable
private fun Section(label: (Int) -> String, section: SettingsSection, lit: () -> Float = { 0f }, flash: () -> Float = { 0f }) {
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    Box(Modifier.height(SectionTitleHeight), contentAlignment = Alignment.BottomStart) {
        MockText(label(section.title), size = 12.sp, weight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(CardGap))
    Card {
        SettingsRow.entries.filter { it.place == SettingsPlace.Section(section) }.forEach { row ->
            val tapped = row == SettingsRow.DISPLAY_SIZE
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(RowHeight)
                    .then(if (tapped) Modifier.tapTarget("display size").drawBehind { drawRect(accent.copy(alpha = rowAlpha(lit(), flash()))) } else Modifier)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MockText(label(row.title), Modifier.weight(1f), size = 10.sp, weight = FontWeight.Normal)
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** The tapped row's accent: lit under the finger, or at the app's flash's alpha while it flashes. */
private fun rowAlpha(lit: Float, flash: Float): Float = maxOf(0.16f * lit, FlashHighlight.PEAK_ALPHA * flash)

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface),
        content = content,
    )
}

/** Settings' search field, [SearchDrawerHeight] tall with its margin: its prompt or what's [typed], and Clear once there is some. */
@Composable
private fun SearchField(label: (Int) -> String, typed: () -> String, focused: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val text = typed()
    Row(
        Modifier
            .padding(vertical = 3.dp)
            .fillMaxWidth()
            .height(SearchDrawerHeight - 6.dp)
            .tapTarget("search")
            .drawBehind { fieldOutline(lerp(colors.outline, colors.primary, focused()), (1f + focused() * 0.5f).dp.toPx()) }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        val caret = Modifier.padding(horizontal = 1.dp).width(1.dp).height(12.dp).graphicsLayer { alpha = focused() }.background(colors.primary)
        if (text.isEmpty()) {
            Box(caret)
            MockText(label(R.string.action_search), Modifier.weight(1f), size = 10.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        } else {
            MockText(text, size = 10.sp, weight = FontWeight.Normal)
            Box(caret)
            Spacer(Modifier.weight(1f))
            Icon(Icons.Filled.Cancel, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
        }
    }
}
