package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.CodeToken
import org.ntust.app.tigerduck.files.LoadedText
import org.ntust.app.tigerduck.files.TextFileSizes
import org.ntust.app.tigerduck.files.TextFiles
import org.ntust.app.tigerduck.files.TextPreviews
import org.ntust.app.tigerduck.files.TextRows
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageMenuSwitch
import java.io.FileNotFoundException

/**
 * A text file, or source code in color, line after line in a fixed-width face, as the iPhone's
 * viewer (tigerduck-app#1238). The app draws the text itself, so nothing in the file is ever run.
 * It is read, split and colored off the main thread, and only the rows on screen are laid out.
 * [onUnreadable] hears of a file that turned out to be no text, once the file [isShown]: one a swipe
 * passes by opens no other app over the file being read.
 */
@Composable
internal fun TextViewer(
    file: ViewedFile,
    options: TextFileOptions,
    isShown: Boolean,
    onFailed: (ViewerFailure) -> Unit,
    onUnreadable: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val failed by rememberUpdatedState(onFailed)
    val unreadable by rememberUpdatedState(onUnreadable)
    val isShownNow by rememberUpdatedState(isShown)
    var loaded by remember(file.uri) { mutableStateOf<LoadedText?>(null) }
    LaunchedEffect(file.uri) {
        val text = try {
            withContext(Dispatchers.IO) { context.load(file) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(ViewerFailure(e))
            return@LaunchedEffect
        }
        if (text != null) {
            loaded = text
        } else {
            // Another app only opens from a screen that is showing.
            snapshotFlow { isShownNow }.first { it }
            lifecycle.withStarted { unreadable() }
        }
    }
    val text = loaded ?: return Reading()
    val note = if (text.truncated) {
        stringResource(R.string.file_viewer_text_truncated, Formatter.formatShortFileSize(context, TextPreviews.LIMIT_BYTES.toLong()))
    } else {
        null
    }
    TextLines(text, options, note)
}

private fun Context.load(file: ViewedFile): LoadedText? {
    val input = contentResolver.openInputStream(file.uri) ?: throw FileNotFoundException("no stream")
    return input.use { TextFiles.load(it, file.name, file.kind) }
}

@Composable
private fun TextLines(loaded: LoadedText, options: TextFileOptions, note: String?) {
    val rows = loaded.rows
    val colors = if (options.darkTheme) CodeColors.Dark else CodeColors.Light
    val style = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        fontSize = with(LocalDensity.current) { shownSize(options).dp.toSp() },
        lineHeight = 1.35.em,
        color = colors.text,
    )
    val gutter = if (options.showsLineNumbers) widthOf("8".repeat(rows.size.toString().length), style) else null
    val letter = letterWidth(style)
    val state = rememberLazyListState()
    val sideways = rememberScrollState()
    val selector = remember(rows, note != null) { TextSelector(rows, state, rowsFrom = if (note != null) 1 else 0) }
    val textStart = with(LocalDensity.current) { (PAGE_PADDING + (gutter?.let { it + GUTTER_GAP } ?: 0.dp)).toPx() }
    selector.textLeft = { textStart - if (options.wrapsLines) 0 else sideways.value }
    val marks = colors.secondary.copy(alpha = 0.7f).takeIf { options.showsWhitespace }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).clipToBounds().selectsText(selector, state, sideways.takeIf { !options.wrapsLines })) {
        // The widest a row has been drawn, for one the guess below falls short of: it is never cut off.
        var drawn by remember(rows, style) { mutableFloatStateOf(0f) }
        var wraps = options.wrapsLines
        val width = if (wraps) {
            Modifier.fillMaxWidth()
        } else {
            // As wide as the widest row from the start, so the page doesn't widen as rows scroll in.
            val candidates = remember(rows) { rows.widest.map { rows.text(it).replace("\t", " ".repeat(TextRows.TAB_COLUMNS)) } }
            val measured = candidates.map { widthOf(it, style) }.reduce { a, b -> max(a, b) }
            val widest = max(measured, with(LocalDensity.current) { (drawn + 1).toDp() })
            val content = widest + (gutter?.let { it + GUTTER_GAP } ?: 0.dp) + PAGE_PADDING * 2
            // A row past what can be laid out wraps there.
            wraps = content > maxLayoutWidth()
            Modifier.horizontalScroll(sideways).width(max(maxWidth, content).coerceAtMost(maxLayoutWidth()))
        }
        LazyColumn(width.fillMaxHeight(), state, contentPadding = PaddingValues(PAGE_PADDING)) {
            note?.let { item(contentType = "note") { TruncatedNote(it, colors.secondary) } }
            items(rows.size, contentType = { "row" }) { row ->
                val density = LocalDensity.current
                val text = remember(loaded, row, colors, letter, density) { loaded.colored(row, colors, letter, density) }
                TextRow(text, row, selector, gutter, style, colors, marks, letter, wraps) { if (it > drawn) drawn = it }
            }
        }
        SelectionHandles(selector)
    }
}

@Composable
private fun TextRow(
    text: RowText,
    row: Int,
    selector: TextSelector,
    gutter: Dp?,
    style: TextStyle,
    colors: CodeColors,
    marks: Color?,
    letter: Float,
    wraps: Boolean,
    onWidth: (Float) -> Unit,
) {
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    val selection = LocalTextSelectionColors.current.backgroundColor
    DisposableEffect(selector, row) { onDispose { selector.laidOut(row, null) } }
    Row {
        if (gutter != null) {
            Text(
                selector.rows.lineNumber(row)?.toString().orEmpty(),
                // Not read out before each line, as on the iPhone.
                Modifier.padding(end = GUTTER_GAP).width(gutter).clearAndSetSemantics {},
                color = colors.secondary,
                textAlign = TextAlign.End,
                softWrap = false,
                style = style,
            )
        }
        Text(
            text.text,
            Modifier.weight(1f)
                .copiedByScreenReader(selector)
                .selectionBehind(layout::value, selection, letter) { selector.inRow(row) }
                .then(if (marks != null) Modifier.whitespaceBehind(layout::value, marks, letter * TextRows.TAB_COLUMNS) else Modifier),
            softWrap = wraps,
            inlineContent = text.tabs,
            onTextLayout = {
                layout.value = it
                selector.laidOut(row, it)
                if (!wraps) onWidth(it.multiParagraph.maxIntrinsicWidth)
            },
            style = style,
        )
    }
}

/** How wide one letter is, in pixels and parts of one: over many, so a rounded pixel doesn't add up along a row. */
@Composable
private fun letterWidth(style: TextStyle): Float {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    return remember(style, LocalDensity.current) {
        measurer.measure("0".repeat(100), style, softWrap = false).multiParagraph.maxIntrinsicWidth / 100
    }
}

/** How much room [text] takes on one line. */
@Composable
private fun widthOf(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val density = LocalDensity.current
    return remember(text, style, density) {
        // A pixel to spare: a width rounded down would cut the last letter.
        with(density) { (measurer.measure(text, style, softWrap = false, maxLines = 1).size.width + 1).toDp() }
    }
}

/** The widest a page is laid out: Compose can't hold a size much past it. */
@Composable
private fun maxLayoutWidth(): Dp = with(LocalDensity.current) { 250_000.toDp() }

/** A row ready to draw: its text, and the room each of the [tabs] in it takes. */
private class RowText(val text: AnnotatedString, val tabs: Map<String, InlineTextContent>)

/**
 * [row]'s text in its colors, a tab as far as the next stop, four [letter]s apart: Android's own
 * stops are 20 pixels apart, which hardly shows. The tab stays in the text, so a copy has it.
 */
private fun LoadedText.colored(row: Int, colors: CodeColors, letter: Float, density: Density): RowText {
    val line = rows.text(row)
    val tabs = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        // In thirds of a letter, as Chinese doesn't take whole ones.
        var column = 0
        for (c in line) {
            if (c != '\t') {
                append(c)
                column += TextRows.thirdsOf(c)
            } else {
                // One at a time, each no wider than a stop: a long run then breaks where the page ends.
                val room = TextRows.TAB_THIRDS - column % TextRows.TAB_THIRDS
                val id = "tab$room"
                if (id !in tabs) tabs[id] = InlineTextContent(tabRoom(letter * room / 3, density)) {}
                appendInlineContent(id, "\t")
                column += room
            }
        }
        spans.within(rows.start(row), rows.end(row)) { start, end, token -> addStyle(SpanStyle(color = colors.of(token)), start, end) }
    }
    return RowText(text, tabs)
}

private fun tabRoom(width: Float, density: Density) =
    Placeholder(with(density) { width.toSp() }, 1.em, PlaceholderVerticalAlign.TextCenter)

@Composable
internal fun TruncatedNote(text: String, color: Color, modifier: Modifier = Modifier.padding(bottom = 8.dp)) {
    Text(text, modifier, color = color, style = MaterialTheme.typography.labelMedium)
}

/** The size [options]' file is drawn at, in dp: the one picked, or the phone's own. */
@Composable
private fun shownSize(options: TextFileOptions): Int = options.fontSize ?: startSize()

/** The size a file starts at: [TextFileSizes.USUAL], as much larger as the phone's own text. */
@Composable
private fun startSize(): Int = TextFileSizes.nearest(with(LocalDensity.current) { TextFileSizes.USUAL.sp.toDp().value })

/** The text viewer's ⋮: the text size, which opens its list, then its switches, which leave the menu open to see each one work. */
@Composable
internal fun textFileMenu(options: TextFileOptions, onOptions: (TextFileOptions) -> Unit) =
    PageMenu(label = stringResource(R.string.action_more_actions)) {
        val shown = shownSize(options)
        var picksSize by remember { mutableStateOf(false) }
        if (picksSize) {
            TextFileSizes.choices(startSize(), shown).forEach { size ->
                SizeItem(size, isPicked = size == shown) {
                    onOptions(options.copy(fontSize = size))
                    picksSize = false
                }
            }
            return@PageMenu
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.file_viewer_font_size, sizeLabel(shown))) },
            leadingIcon = { Icon(Icons.Filled.FormatSize, contentDescription = null) },
            trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
            onClick = { picksSize = true },
        )
        PageMenuSwitch(stringResource(R.string.file_viewer_show_whitespace), options.showsWhitespace, { onOptions(options.copy(showsWhitespace = it)) }, icon = Icons.Filled.SpaceBar)
        PageMenuSwitch(stringResource(R.string.file_viewer_wrap_lines), options.wrapsLines, { onOptions(options.copy(wrapsLines = it)) }, icon = Icons.AutoMirrored.Filled.WrapText)
        PageMenuSwitch(stringResource(R.string.file_viewer_line_numbers), options.showsLineNumbers, { onOptions(options.copy(showsLineNumbers = it)) }, icon = Icons.Filled.FormatListNumbered)
        PageMenuSwitch(stringResource(R.string.file_viewer_dark_theme), options.darkTheme, { onOptions(options.copy(darkTheme = it)) }, icon = Icons.Filled.DarkMode)
    }

/** One size of the list, with a tick on the one shown, which TalkBack says is selected. */
@Composable
private fun SizeItem(size: Int, isPicked: Boolean, onPick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(sizeLabel(size)) },
        trailingIcon = if (isPicked) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
        onClick = onPick,
        modifier = Modifier.semantics {
            role = Role.RadioButton
            selected = isPicked
        },
    )
}

private fun sizeLabel(size: Int) = "${size}px"

/** Xcode's default editor colors, which the iPhone's viewer uses too. */
internal class CodeColors(val background: Color, val text: Color, val secondary: Color, private val tokens: Map<CodeToken, Color>) {
    fun of(token: CodeToken): Color = tokens.getValue(token)

    companion object {
        val Light = CodeColors(
            background = Color.White, text = Color(0xFF262626), secondary = Color(0xFF6B6B70),
            tokens = mapOf(
                CodeToken.COMMENT to Color(0xFF5D6C79), CodeToken.STRING to Color(0xFFC41A16), CodeToken.NUMBER to Color(0xFF1C00CF),
                CodeToken.KEYWORD to Color(0xFF9B2393), CodeToken.META to Color(0xFF643820), CodeToken.ATTRIBUTE to Color(0xFF0F68A0),
                CodeToken.ADDED to Color(0xFF1E6B2B), CodeToken.REMOVED to Color(0xFFC41A16),
            ),
        )
        val Dark = CodeColors(
            background = Color(0xFF1F1F24), text = Color(0xFFDFDFE0), secondary = Color(0xFF98989F),
            tokens = mapOf(
                CodeToken.COMMENT to Color(0xFF7F8C98), CodeToken.STRING to Color(0xFFFF8170), CodeToken.NUMBER to Color(0xFFD9C97C),
                CodeToken.KEYWORD to Color(0xFFFF7AB2), CodeToken.META to Color(0xFFFFA14F), CodeToken.ATTRIBUTE to Color(0xFF6BDFFF),
                CodeToken.ADDED to Color(0xFF84D98B), CodeToken.REMOVED to Color(0xFFFF8170),
            ),
        )
    }
}

private val PAGE_PADDING = 16.dp
private val GUTTER_GAP = 12.dp
