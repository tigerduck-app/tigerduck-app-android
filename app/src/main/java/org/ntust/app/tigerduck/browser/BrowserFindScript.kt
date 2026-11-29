package org.ntust.app.tigerduck.browser

/**
 * The page side of find, as iOS's `BrowserFindScript.source`, run with `action`, `ranges`,
 * `index`, `budget` and `dark` ([BrowserFind]). A run is the text nodes of one stretch of inline
 * text, so a phrase split by `<b>`, `<i>`, a `<span>` or `display: contents` still matches; a
 * block, a line break or skipped content that shows ends it. Editable text, SVG and text hidden by
 * `display` or `visibility` are skipped. A frame from the page's own site, an `<iframe>` or a
 * frameset's `<frame>`, is searched where it sits, its own frames too, when it shows as text must
 * (not hidden, not of no size, rendered), and its matches are highlighted, centered and dimmed
 * around in its own document; another site's frame has no document the page may read, and is left
 * out, as the iPhone leaves out every frame. It keeps its state on `window`, as the WebView has no
 * script world apart from the page's.
 *
 * Matches are painted as two CSS custom highlights, every match and the current one, as on the
 * iPhone (tigerduck-app 926c6659): the page's text nodes stay as they are, so a page script that
 * holds one and changes it while find is on changes the page as it meant to. Their style goes in a
 * constructed style sheet, which a page's content security policy does not refuse as it does a
 * `<style>` element. The WebView darkens a highlight's text but not its background, so on a page
 * it darkens (`dark`) the highlights are dark under light text. A WebView with no highlight API
 * (before Chromium 105) wraps the matches in `<mark>`s instead, which keep their colors on a page
 * the WebView darkens; their text goes back into the page's nodes when find ends.
 *
 * The current match is centered in each box that scrolls it, and then, by a probe in its place, in
 * the page, which fills the space the bars and the keyboard leave, so its middle is theirs; the
 * rest of the page is dimmed. A match whose text the page has since replaced is a collapsed range,
 * and neither moves nor dims the page.
 */
internal object BrowserFindScript {
    const val SOURCE = """var marker = 'data-tigerduck-find';
var all = 'tigerduck-find', shown = 'tigerduck-find-current';
function registry(view) {
  return view && view.CSS && view.CSS.highlights && view.Highlight ? view.CSS.highlights : null;
}
var highlights = !!registry(window);
function clearIn(doc) {
  var found = registry(doc.defaultView);
  if (found) {
    found.delete(all);
    found.delete(shown);
  }
  doc.querySelectorAll('[' + marker + '-light], style[' + marker + ']').forEach(function(element) { element.remove(); });
  // Wrapping split one text node into the original, the mark and a new rest; joining them back
  // into the original keeps the nodes a page script may hold, which normalize() would merge away.
  doc.querySelectorAll('mark[' + marker + ']').forEach(function(mark) {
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
}
function clear() {
  (window.tigerduckFindSheets || []).forEach(function(kept) {
    try {
      kept[0].adoptedStyleSheets = kept[0].adoptedStyleSheets.filter(function(sheet) { return sheet !== kept[1]; });
    } catch (e) {}
  });
  (window.tigerduckFindDocs || []).concat([document]).forEach(function(doc) {
    try { clearIn(doc); } catch (e) {}
  });
  window.tigerduckFindRuns = [];
  window.tigerduckFindMatches = [];
  window.tigerduckFindDocs = [];
  window.tigerduckFindSheets = [];
  window.tigerduckFindLight = null;
  window.tigerduckFindCurrent = -1;
  return 0;
}
function styleOf(node) {
  return node.ownerDocument.defaultView.getComputedStyle(node);
}
function blockOf(element) {
  while (element !== element.ownerDocument.body && /^(inline|contents)$/.test(styleOf(element).display)) {
    element = element.parentElement;
  }
  return element;
}
// Whether a frame shows, as text must: not hidden, here or above it in its page, nor of no size, nor
// left out of the rendering (checkVisibility, where the WebView has it). Its own document's text
// cannot tell, as hiding does not pass into a frame.
function shows(frame) {
  if (styleOf(frame).visibility !== 'visible' || frame.getClientRects().length === 0) return false;
  var box = frame.getBoundingClientRect();
  if (box.width === 0 || box.height === 0) return false;
  return !frame.checkVisibility || frame.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true });
}
// The box scrolls with the page; a scrolled frame or a new layout moves the match under it.
function listen(view) {
  if (view.tigerduckFindListens) return;
  view.tigerduckFindListens = true;
  view.addEventListener('scroll', spotlight, true);
  view.addEventListener('resize', spotlight);
}
// Null once the walk has taken longer than `budget` milliseconds: the search finds nothing then.
function texts() {
  clear();
  var runs = [], docs = [], started = performance.now(), late = false;
  function walk(doc) {
    if (!doc.body) return;
    docs.push(doc);
    listen(doc.defaultView);
    var run = null, block = null;
    var walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
      acceptNode: function(node) {
        if (late || performance.now() - started > budget) {
          late = true;
          return NodeFilter.FILTER_REJECT;
        }
        if (node.nodeType === Node.ELEMENT_NODE) {
          var display = styleOf(node).display;
          // Nothing under it shows, a block inside included.
          if (display === 'none') return NodeFilter.FILTER_REJECT;
          if (node.localName === 'iframe' || node.localName === 'frame') {
            run = null;
            // Another site's frame has no document this page may read, and is left out.
            var inner = null;
            try { inner = shows(node) ? node.contentDocument : null; } catch (e) {}
            if (inner && docs.indexOf(inner) < 0) walk(inner);
            return NodeFilter.FILTER_REJECT;
          }
          var skipped = node.isContentEditable || node.matches('script, style, noscript, textarea, select, template, svg');
          // The walk never stops at an element, so one that shows between two texts ends the run here.
          if (skipped || node.localName === 'br' || !/^(inline|contents)$/.test(display)) run = null;
          return skipped ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP;
        }
        var parent = node.parentElement;
        if (!parent || styleOf(parent).visibility !== 'visible') return NodeFilter.FILTER_REJECT;
        while (parent && styleOf(parent).display === 'contents') parent = parent.parentElement;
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
  }
  walk(document);
  window.tigerduckFindDocs = docs;
  if (late) return null;
  runs = runs.filter(function(run) { return run.text.trim(); });
  window.tigerduckFindRuns = runs;
  return runs.map(function(run) { return run.text; });
}
// Each match as the ranges of its pieces, one per text node it spans; none of a match whose text a
// page script changed since it was read.
function piecesOf(found, runs) {
  var run = runs[found[0]];
  if (!run) return [];
  // The last node starting at or before the match, by the offsets kept as the texts were read.
  var low = 0, high = run.nodes.length - 1;
  while (low < high) {
    var middle = (low + high + 1) >> 1;
    if (run.starts[middle] <= found[1]) low = middle; else high = middle - 1;
  }
  var pieces = [];
  for (var i = low; i < run.nodes.length && run.starts[i] < found[2]; i++) {
    var node = run.nodes[i], value = run.values[i];
    if (!node.isConnected || node.nodeValue !== value) return [];
    var start = Math.max(found[1] - run.starts[i], 0), end = Math.min(found[2] - run.starts[i], value.length);
    if (start >= end) continue;
    var range = node.ownerDocument.createRange();
    range.setStart(node, start);
    range.setEnd(node, end);
    pieces.push(range);
  }
  return pieces;
}
// In a constructed sheet where there is one, which no content security policy refuses. The WebView
// darkens a light page's text but not a highlight's background: there the highlights are dark,
// under light text.
function addStyle(doc) {
  var colors = dark ? ['#FFF', '#6B5200', '#B06A00'] : ['#000', '#FFE8A3', '#FFB340'];
  var css = '::highlight(' + all + ') { color: ' + colors[0] + '; background-color: ' + colors[1] + ' } '
    + '::highlight(' + shown + ') { color: ' + colors[0] + '; background-color: ' + colors[2] + ' }';
  try {
    var sheet = new doc.defaultView.CSSStyleSheet();
    sheet.replaceSync(css);
    doc.adoptedStyleSheets = doc.adoptedStyleSheets.concat([sheet]);
    (window.tigerduckFindSheets = window.tigerduckFindSheets || []).push([doc, sheet]);
    return;
  } catch (e) {}
  var style = doc.createElement('style');
  style.setAttribute(marker, '');
  style.textContent = css;
  (doc.head || doc.documentElement).appendChild(style);
}
function paint(name, pieces, priority) {
  (window.tigerduckFindDocs || []).forEach(function(doc) {
    var view = doc.defaultView, own = pieces.filter(function(range) { return range.startContainer.ownerDocument === doc; });
    var found = registry(view);
    if (!found) return;
    if (!own.length) return found.delete(name);
    var highlight = new view.Highlight();
    own.forEach(function(range) { highlight.add(range); });
    highlight.priority = priority;
    found.set(name, highlight);
  });
}
// From the last piece back, so wrapping one leaves the offsets before it in place.
function wrap(matches) {
  var pieces = [];
  matches.forEach(function(match, count) { match.forEach(function(range) { pieces.push([range, count]); }); });
  var marks = matches.map(function() { return []; });
  for (var i = pieces.length - 1; i >= 0; i--) {
    var mark = pieces[i][0].startContainer.ownerDocument.createElement('mark');
    mark.setAttribute(marker, pieces[i][1]);
    // Only light: a page the WebView darkens leaves the marks' colors as they are.
    mark.style.cssText = 'color: #000; background: #FFE8A3; border-radius: 3px; padding: 0; box-shadow: none; color-scheme: only light';
    pieces[i][0].surroundContents(mark);
    marks[pieces[i][1]].unshift(mark);
  }
  return marks.map(function(own) {
    return own.map(function(mark) {
      var range = mark.ownerDocument.createRange();
      range.selectNodeContents(mark);
      return range;
    });
  });
}
function mark() {
  var runs = window.tigerduckFindRuns || [];
  var matches = ranges.map(function(found) { return piecesOf(found, runs); }).filter(function(pieces) { return pieces.length; });
  if (highlights && matches.length) {
    (window.tigerduckFindDocs || []).forEach(addStyle);
    paint(all, [].concat.apply([], matches), 0);
  } else {
    matches = wrap(matches);
  }
  window.tigerduckFindMatches = matches;
  return matches.length;
}
// The current match's pieces the page still shows: a piece whose text it replaced is collapsed.
function current() {
  var pieces = (window.tigerduckFindMatches || [])[window.tigerduckFindCurrent] || [];
  return pieces.filter(function(range) { return !range.collapsed; });
}
// A clear box over the current match whose shadow dims the rest of the page, as Safari's find does.
function spotlight() {
  var pieces = current(), light = window.tigerduckFindLight;
  var doc = pieces.length ? pieces[0].startContainer.ownerDocument : null;
  if (light && (!doc || light.ownerDocument !== doc)) {
    light.remove();
    light = window.tigerduckFindLight = null;
  }
  if (!doc) return;
  var box = pieces.reduce(function(box, range) {
    var r = range.getBoundingClientRect();
    return [Math.min(box[0], r.left), Math.min(box[1], r.top), Math.max(box[2], r.right), Math.max(box[3], r.bottom)];
  }, [Infinity, Infinity, -Infinity, -Infinity]);
  if (!light) {
    light = window.tigerduckFindLight = doc.createElement('div');
    light.setAttribute(marker + '-light', '');
    doc.documentElement.appendChild(light);
  }
  var view = doc.defaultView;
  light.style.cssText = 'position: absolute; z-index: 2147483647; pointer-events: none; border-radius: 3px; color-scheme: only light; '
    + 'box-shadow: 0 0 0 100000px rgba(0, 0, 0, 0.35); left: ' + (box[0] + view.scrollX) + 'px; top: ' + (box[1] + view.scrollY)
    + 'px; width: ' + (box[2] - box[0]) + 'px; height: ' + (box[3] - box[1]) + 'px';
}
// Centered in each box that scrolls it, from the innermost out; then a probe in its place, which
// the page's own scrollIntoView centers in the page, frames and all. Across, only a match out of
// view moves.
function centre(range) {
  var r = range.getBoundingClientRect(), rect = [r.left, r.top, r.right, r.bottom];
  var doc = range.startContainer.ownerDocument, view = doc.defaultView;
  for (var box = range.startContainer.parentElement; box && box !== doc.body && box !== doc.documentElement; box = box.parentElement) {
    var style = view.getComputedStyle(box), b = box.getBoundingClientRect(), before;
    if (box.scrollHeight > box.clientHeight && /auto|scroll/.test(style.overflowY)) {
      before = box.scrollTop;
      box.scrollTop += (rect[1] + rect[3] - b.top - b.bottom) / 2;
      rect[1] -= box.scrollTop - before;
      rect[3] -= box.scrollTop - before;
    }
    if (box.scrollWidth > box.clientWidth && /auto|scroll/.test(style.overflowX) && (rect[0] < b.left || rect[2] > b.right)) {
      before = box.scrollLeft;
      box.scrollLeft += (rect[0] + rect[2] - b.left - b.right) / 2;
      rect[0] -= box.scrollLeft - before;
      rect[2] -= box.scrollLeft - before;
    }
  }
  var probe = doc.createElement('div');
  probe.style.cssText = 'position: absolute; visibility: hidden; pointer-events: none; left: ' + (rect[0] + view.scrollX) + 'px; top: '
    + (rect[1] + view.scrollY) + 'px; width: ' + Math.max(rect[2] - rect[0], 1) + 'px; height: ' + Math.max(rect[3] - rect[1], 1) + 'px';
  doc.documentElement.appendChild(probe);
  probe.scrollIntoView({ block: 'center', inline: 'nearest' });
  probe.remove();
}
function select() {
  window.tigerduckFindCurrent = index;
  var pieces = current();
  if (highlights) {
    paint(shown, pieces, 1);
  } else {
    (window.tigerduckFindDocs || []).forEach(function(doc) {
      doc.querySelectorAll('mark[' + marker + ']').forEach(function(mark) {
        mark.style.background = Number(mark.getAttribute(marker)) === index ? '#FFB340' : '#FFE8A3';
      });
    });
  }
  if (pieces.length) centre(pieces[0]);
  spotlight();
  return pieces.length ? 1 : 0;
}
if (action === 'texts') return texts();
if (action === 'mark') return mark();
if (action === 'select') return select();
return clear();"""
}
