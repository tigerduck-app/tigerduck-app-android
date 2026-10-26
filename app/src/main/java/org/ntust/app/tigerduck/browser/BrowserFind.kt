package org.ntust.app.tigerduck.browser

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** How find in page reads what is typed: as it is, or as a regular expression. */
enum class FindMode { PLAIN, REGEX }

/**
 * Find in page, as the iPhone's: the page script ([SCRIPT]) collects the page's text in runs and
 * marks the matches; matching ([ranges]) runs in the app, off the main thread, where a slow
 * regular expression can be stopped. Run in the page, it would hold the page's thread until done.
 * The WebView's own find (`findAllAsync`) has no regular expressions.
 */
object BrowserFind {
    /** Safari stops at a thousand matches too; more would only slow the page. */
    const val LIMIT = 1000

    /** How long a whole search may take: a pattern that runs out of time finds nothing. */
    const val BUDGET_MS = 500L

    /**
     * Each match of [query] in [texts] as `[text, start, end]`, in the UTF-16 offsets the DOM
     * counts, ignoring case, up to [LIMIT]. Plain text matches any run of white space where the
     * query has one, at its ends too, as a page's source line breaks show as a single space. None
     * for a query of only white space or an expression that does not compile, and none once the
     * search has run past [budgetMs]: `java.util.regex` has no timeout of its own, so the text is
     * read through [DeadlineChars], which stops a pattern that backtracks exponentially, such as
     * `(a+)+\1$` over a long run of `a`. Empty matches are skipped.
     */
    fun ranges(
        query: String,
        mode: FindMode,
        texts: List<String>,
        budgetMs: Long = BUDGET_MS,
        nanoTime: () -> Long = System::nanoTime,
    ): List<List<Int>> {
        if (mode == FindMode.PLAIN && query.isBlank()) return emptyList()
        val source = when (mode) {
            FindMode.REGEX -> query
            // Kept at the ends too: a space typed there must be there.
            FindMode.PLAIN -> WHITE_SPACE.split(query, -1).joinToString("\\s+") { if (it.isEmpty()) "" else Pattern.quote(it) }
        }
        val pattern = try {
            Pattern.compile(source, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE or Pattern.UNICODE_CHARACTER_CLASS)
        } catch (_: PatternSyntaxException) {
            return emptyList()
        }
        val deadline = nanoTime() + budgetMs * 1_000_000
        val found = mutableListOf<List<Int>>()
        try {
            for ((index, text) in texts.withIndex()) {
                if (found.size >= LIMIT) break
                if (nanoTime() > deadline) return emptyList()
                val matcher = pattern.matcher(DeadlineChars(text, deadline, nanoTime))
                while (found.size < LIMIT && matcher.find()) {
                    if (matcher.end() > matcher.start()) found += listOf(index, matcher.start(), matcher.end())
                }
            }
        } catch (_: DeadlinePassed) {
            return emptyList()
        } catch (_: StackOverflowError) {
            // A deeply nested pattern on a long run: no answer is better than a crash.
            return emptyList()
        }
        return found
    }

    /** Unicode white space, the no-break space a page often has among it, as ICU's `\s` reads it. */
    private val WHITE_SPACE: Pattern = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS)

    private object DeadlinePassed : RuntimeException() {
        private fun readResolve(): Any = DeadlinePassed
        override fun fillInStackTrace(): Throwable = this
    }

    /**
     * [chars] as the matcher reads them, which throws once [deadline] has passed: the matcher
     * reads every character it tries through [get], so a slow match stops on its next read.
     * The clock is read every so many reads, as reading it each time would slow every search.
     */
    private class DeadlineChars(
        private val chars: CharSequence,
        private val deadline: Long,
        private val nanoTime: () -> Long,
    ) : CharSequence {
        private var reads = 0

        override val length: Int get() = chars.length

        override fun get(index: Int): Char {
            if ((++reads and 0xFF) == 0 && nanoTime() > deadline) throw DeadlinePassed
            return chars[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            DeadlineChars(chars.subSequence(startIndex, endIndex), deadline, nanoTime)

        override fun toString(): String = chars.toString()
    }

    /**
     * Collects the page's text: its runs' texts, a JSON array of strings, in the order [mark] names
     * them; null (`null` in JSON) once the walk has taken longer than [budgetMs].
     */
    fun texts(budgetMs: Long = BUDGET_MS): String = call("texts", budgetMs = budgetMs)

    /** Wraps [ranges], each `[run, start, end]`, in marks; gives how many matches it marked. */
    fun mark(ranges: List<List<Int>>): String = call("mark", ranges.joinToString(",", "[", "]") { it.joinToString(",", "[", "]") })

    /** Makes match [index] the current one: it is scrolled to the middle, and the rest of the page dimmed. */
    fun select(index: Int): String = call("select", index = index)

    /** Takes the marks and the dimming away, leaving the page's text nodes as they were. */
    fun clear(): String = call("clear")

    private fun call(action: String, ranges: String = "[]", index: Int = 0, budgetMs: Long = BUDGET_MS): String =
        "(function(action, ranges, index, budget) {\n$SCRIPT\n})('$action', $ranges, $index, $budgetMs);"

    /**
     * The page side of find, as iOS's `BrowserFindScript.source`, run with `action`, `ranges`,
     * `index` and `budget`. A run is the text nodes of one stretch of inline text, so a phrase split
     * by `<b>`, `<i>`, a `<span>` or `display: contents` still matches; a block, a line break or
     * skipped content that shows ends it. Editable text, SVG and text hidden by `display` or
     * `visibility` are skipped. It keeps its runs on `window`, as the WebView has no script world
     * apart from the page's. The current match is centered with the page's own `scrollIntoView`:
     * the page fills the space the bars and the keyboard leave, so its middle is theirs, and every
     * scrolled box the match is in moves too.
     */
    internal const val SCRIPT = """var marker = 'data-tigerduck-find';
var marks = function() { return document.querySelectorAll('mark[' + marker + ']'); };
function clear() {
  window.tigerduckFindRuns = [];
  window.tigerduckFindCurrent = -1;
  var light = document.querySelector('[' + marker + '-light]');
  if (light) light.remove();
  // Wrapping split one text node into the original, the mark and a new rest; joining them back
  // into the original keeps the nodes a page script may hold, which normalize() would merge away.
  marks().forEach(function(mark) {
    var before = mark.previousSibling, after = mark.nextSibling;
    if (before && before.nodeType === Node.TEXT_NODE && after && after.nodeType === Node.TEXT_NODE) {
      before.data += mark.textContent + after.data;
      after.remove();
      mark.remove();
      return;
    }
    while (mark.firstChild) mark.parentNode.insertBefore(mark.firstChild, mark);
    mark.remove();
  });
  return 0;
}
function blockOf(element) {
  while (element !== document.body && /^(inline|contents)$/.test(getComputedStyle(element).display)) {
    element = element.parentElement;
  }
  return element;
}
// Null once the walk has taken longer than `budget` milliseconds: the search finds nothing then.
function texts() {
  clear();
  if (!document.body) return [];
  var runs = [], run = null, block = null, started = performance.now(), late = false;
  var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
    acceptNode: function(node) {
      if (late || performance.now() - started > budget) {
        late = true;
        return NodeFilter.FILTER_REJECT;
      }
      if (node.nodeType === Node.ELEMENT_NODE) {
        var display = getComputedStyle(node).display;
        // Nothing under it shows, a block inside included.
        if (display === 'none') return NodeFilter.FILTER_REJECT;
        var skipped = node.isContentEditable || node.matches('script, style, noscript, textarea, select, template, svg');
        // The walk never stops at an element, so one that shows between two texts ends the run here.
        if (skipped || node.localName === 'br' || !/^(inline|contents)$/.test(display)) run = null;
        return skipped ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP;
      }
      var parent = node.parentElement;
      if (!parent || getComputedStyle(parent).visibility !== 'visible') return NodeFilter.FILTER_REJECT;
      while (parent && getComputedStyle(parent).display === 'contents') parent = parent.parentElement;
      if (!parent || parent.getClientRects().length === 0) return NodeFilter.FILTER_REJECT;
      return NodeFilter.FILTER_ACCEPT;
    }
  });
  while (walker.nextNode()) {
    var node = walker.currentNode;
    var nodeBlock = blockOf(node.parentElement);
    if (!run || nodeBlock !== block) {
      run = { nodes: [], starts: [], values: [], text: '' };
      runs.push(run);
      block = nodeBlock;
    }
    run.nodes.push(node);
    run.starts.push(run.text.length);
    run.values.push(node.nodeValue);
    run.text += node.nodeValue;
  }
  if (late) return null;
  runs = runs.filter(function(run) { return run.text.trim(); });
  window.tigerduckFindRuns = runs;
  return runs.map(function(run) { return run.text; });
}
function mark() {
  var runs = window.tigerduckFindRuns || [];
  var pieces = [], count = 0;
  ranges.forEach(function(found) {
    var run = runs[found[0]];
    if (!run) return;
    // The last node starting at or before the match, by the offsets kept as the texts were read.
    var low = 0, high = run.nodes.length - 1;
    while (low < high) {
      var middle = (low + high + 1) >> 1;
      if (run.starts[middle] <= found[1]) low = middle; else high = middle - 1;
    }
    var own = [];
    for (var i = low; i < run.nodes.length && run.starts[i] < found[2]; i++) {
      var node = run.nodes[i], value = run.values[i];
      // A page script changed the text since it was read: none of this match is marked.
      if (!node.isConnected || node.nodeValue !== value) return;
      var start = Math.max(found[1] - run.starts[i], 0), end = Math.min(found[2] - run.starts[i], value.length);
      if (start < end) own.push([node, start, end, count]);
    }
    if (!own.length) return;
    own.forEach(function(piece) { pieces.push(piece); });
    count++;
  });
  // From the last piece back, so wrapping one leaves the offsets before it in place.
  for (var i = pieces.length - 1; i >= 0; i--) {
    var range = document.createRange();
    range.setStart(pieces[i][0], pieces[i][1]);
    range.setEnd(pieces[i][0], pieces[i][2]);
    var mark = document.createElement('mark');
    mark.setAttribute(marker, pieces[i][3]);
    // Only light: a page the WebView darkens leaves the marks' colors as they are.
    mark.style.cssText = 'color: #000; background: #FFE8A3; border-radius: 3px; padding: 0; box-shadow: none; color-scheme: only light';
    range.surroundContents(mark);
  }
  return count;
}
function current() {
  return document.querySelectorAll('mark[' + marker + '="' + window.tigerduckFindCurrent + '"]');
}
// A clear box over the current match whose shadow dims the rest of the page, as Safari's find does.
function spotlight() {
  var light = document.querySelector('[' + marker + '-light]'), shown = current();
  if (!shown.length) return light && light.remove();
  var box = Array.prototype.reduce.call(shown, function(box, mark) {
    var r = mark.getBoundingClientRect();
    return [Math.min(box[0], r.left), Math.min(box[1], r.top), Math.max(box[2], r.right), Math.max(box[3], r.bottom)];
  }, [Infinity, Infinity, -Infinity, -Infinity]);
  if (!light) {
    light = document.createElement('div');
    light.setAttribute(marker + '-light', '');
    document.documentElement.appendChild(light);
  }
  light.style.cssText = 'position: absolute; z-index: 2147483647; pointer-events: none; border-radius: 3px; color-scheme: only light; '
    + 'box-shadow: 0 0 0 100000px rgba(0, 0, 0, 0.35); left: ' + (box[0] + scrollX) + 'px; top: ' + (box[1] + scrollY)
    + 'px; width: ' + (box[2] - box[0]) + 'px; height: ' + (box[3] - box[1]) + 'px';
}
// The box scrolls with the page; a scrolled frame or a new layout moves the match under it.
if (!window.tigerduckFindListens) {
  window.tigerduckFindListens = true;
  addEventListener('scroll', spotlight, true);
  addEventListener('resize', spotlight);
}
function select() {
  window.tigerduckFindCurrent = index;
  marks().forEach(function(mark) {
    mark.style.background = Number(mark.getAttribute(marker)) === index ? '#FFB340' : '#FFE8A3';
  });
  var shown = current()[0];
  // The page fills the space the bars and the keyboard leave, so its middle is theirs; every
  // scrolled box the match is in moves too. Across, only a match out of view moves the page.
  if (shown) shown.scrollIntoView({ block: 'center', inline: 'nearest' });
  spotlight();
  return shown ? 1 : 0;
}
if (action === 'texts') return texts();
if (action === 'mark') return mark();
if (action === 'select') return select();
return clear();"""
}
