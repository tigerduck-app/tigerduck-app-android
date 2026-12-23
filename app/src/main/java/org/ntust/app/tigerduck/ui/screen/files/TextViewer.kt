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
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.CodeToken
import org.ntust.app.tigerduck.files.LoadedText
import org.ntust.app.tigerduck.files.TextFiles
import org.ntust.app.tigerduck.files.TextPreviews
import org.ntust.app.tigerduck.files.TextRows
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageMenuSwitch
import org.ntust.app.tigerduck.ui.component.TextSizeRow
import java.io.FileNotFoundException

/**
 * A text file, or source code in color, line after line in a fixed-width face, as the iPhone's
 * viewer (tigerduck-app#1238). The app draws the text itself, so nothing in the file is ever run.
 * It is read, split and colored off the main thread, and only the rows on screen are laid out.
 * [onUnreadable] hears of a file that turned out to be no text.
 */
@Composable
internal fun TextViewer(file: ViewedFile, options: TextFileOptions, onFailed: (ViewerFailure) -> Unit, onUnreadable: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val failed by rememberUpdatedState(onFailed)
    val unreadable by rememberUpdatedState(onUnreadable)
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
        // Another app only opens from a screen that is showing.
        if (text != null) loaded = text else lifecycle.withStarted { unreadable() }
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
        fontSize = (13f * options.textZoom / 100).sp,
        lineHeight = 1.35.em,
        color = colors.text,
    )
    val gutter = if (options.showsLineNumbers) widthOf("8".repeat(rows.size.toString().length), style) else null
    val state = rememberLazyListState()
    val sideways = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val width = if (options.wrapsLines) {
            Modifier.fillMaxWidth()
        } else {
            // As wide as the widest row from the start, so the page doesn't widen as rows scroll in.
            val widest = widthOf(remember(rows) { rows.text(rows.widest) }, style)
            val content = widest + (gutter?.let { it + GUTTER_GAP } ?: 0.dp) + PAGE_PADDING * 2
            Modifier.horizontalScroll(sideways).width(max(maxWidth, content).coerceAtMost(maxLayoutWidth()))
        }
        SelectionContainer {
            LazyColumn(width.fillMaxHeight(), state, contentPadding = PaddingValues(PAGE_PADDING)) {
                note?.let { item(contentType = "note") { DisableSelection { TruncatedNote(it, colors.secondary) } } }
                items(rows.size, contentType = { "row" }) { row ->
                    val text = remember(loaded, row, colors) { loaded.colored(row, colors) }
                    TextRow(text, rows.lineNumber(row), gutter, style, colors, wraps = options.wrapsLines)
                }
            }
        }
    }
}

@Composable
private fun TextRow(text: AnnotatedString, lineNumber: Int?, gutter: Dp?, style: TextStyle, colors: CodeColors, wraps: Boolean) {
    Row {
        if (gutter != null) {
            DisableSelection {
                Text(
                    lineNumber?.toString().orEmpty(),
                    // Not read out before each line, as on the iPhone.
                    Modifier.padding(end = GUTTER_GAP).width(gutter).clearAndSetSemantics {},
                    color = colors.secondary,
                    textAlign = TextAlign.End,
                    softWrap = false,
                    style = style,
                )
            }
        }
        Text(text, Modifier.weight(1f), softWrap = wraps, style = style)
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

/** The widest a page is laid out: Compose can't hold a size much past it, and a row that long is scrolled to by nobody. */
@Composable
private fun maxLayoutWidth(): Dp = with(LocalDensity.current) { 250_000.toDp() }

/** [row]'s text in its colors. */
private fun LoadedText.colored(row: Int, colors: CodeColors): AnnotatedString = buildAnnotatedString {
    append(rows.text(row))
    spans.within(rows.start(row), rows.end(row)) { start, end, token -> addStyle(SpanStyle(color = colors.of(token)), start, end) }
}

@Composable
internal fun TruncatedNote(text: String, color: Color, modifier: Modifier = Modifier.padding(bottom = 8.dp)) {
    Text(text, modifier, color = color, style = MaterialTheme.typography.labelMedium)
}

/** The text viewer's ⋮: the text size, then its three switches, which leave the menu open to see each one work. */
@Composable
internal fun textFileMenu(options: TextFileOptions, onOptions: (TextFileOptions) -> Unit) =
    PageMenu(label = stringResource(R.string.action_more_actions)) {
        TextSizeRow(options.textZoom) { onOptions(options.copy(textZoom = it)) }
        PageMenuSwitch(stringResource(R.string.file_viewer_wrap_lines), options.wrapsLines, { onOptions(options.copy(wrapsLines = it)) })
        PageMenuSwitch(stringResource(R.string.file_viewer_line_numbers), options.showsLineNumbers, { onOptions(options.copy(showsLineNumbers = it)) })
        PageMenuSwitch(stringResource(R.string.file_viewer_dark_theme), options.darkTheme, { onOptions(options.copy(darkTheme = it)) })
    }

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
