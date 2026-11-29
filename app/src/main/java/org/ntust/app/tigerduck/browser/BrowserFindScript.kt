package org.ntust.app.tigerduck.browser

/**
 * The page side of find, as iOS's `BrowserFindScript.source`, run with `action`, `ranges`,
 * `index`, `budget` and `dark` ([BrowserFind]). A run is the text nodes of one stretch of inline
 * text, so a phrase split by `<b>`, `<i>`, a `<span>` or `display: contents` still matches; a
 * block, a line break or skipped content that shows ends it. Editable text, SVG and text hidden by
 * `display` or `visibility` are skipped. The walk stops outright once it has taken longer than
 * `budget`, and the search finds nothing then.
 *
 * A frame from the page's own site, an `<iframe>` or a frameset's `<frame>`, is searched where it
 * sits, its own frames too, when it shows as text must (not hidden, not of no size, rendered), and
 * its matches are highlighted, centered and dimmed around in its own document; another site's frame
 * has no document the page may read, and is left out, as the iPhone leaves out every frame. A web
 * component's open shadow root is searched as it shows, in its host's place, the text slotted into
 * it where its slots are; a closed one cannot be reached, and is left out. It keeps its state on
 * `window`, as the WebView has no script world apart from the page's.
 *
 * Matches are painted as two CSS custom highlights, every match and the current one, as on the
 * iPhone (tigerduck-app 926c6659): the page's text nodes stay as they are, so a page script that
 * holds one and changes it while find is on changes the page as it meant to. Their style goes in a
 * constructed style sheet, the document's and each shadow root's, which a page's content security
 * policy does not refuse as it does a `<style>` element. The WebView darkens a highlight's text but
 * not its background, so on a page it darkens (`dark`) the highlights are dark under light text. A
 * WebView with no highlight API (before Chromium 105) changes nothing in the page either: the matches
 * are counted, and the current one is the page's selection.
 *
 * The current match is centered in each box that scrolls it, and then, by a probe in its place, in
 * the page, which fills the space the bars and the keyboard leave, so its middle is theirs; the
 * rest of the page is dimmed. A match whose text the page has since replaced is a collapsed range,
 * and neither moves nor dims the page.
 */
internal object BrowserFindScript {
    const val SOURCE = """var marker = 'data-tigerduck-find';
var all = 'tigerduck-find', shown = 'tigerduck-find-current';
// Thrown out of the walk once its budget is spent, which stops it where it is.
var late = { late: true };
function registry(view) {
  return view && view.CSS && view.CSS.highlights && view.Highlight ? view.CSS.highlights : null;
}
var highlights = !!registry(window);
// The element a node shows in: its slot where one holds it, else its parent, a shadow root's host above its top.
function up(node) {
  return node.assignedSlot || node.parentElement || (node.parentNode && node.parentNode.host) || null;
}
// The documents and the open shadow roots the last walk went through.
function scopes() {
  return (window.tigerduckFindDocs || []).concat(window.tigerduckFindRoots || []);
}
function clearIn(scope) {
  var found = scope.nodeType === Node.DOCUMENT_NODE ? registry(scope.defaultView) : null;
  if (found) {
    found.delete(all);
    found.delete(shown);
  }
  scope.querySelectorAll('[' + marker + '-light], style[' + marker + ']').forEach(function(element) { element.remove(); });
}
function clear() {
  (window.tigerduckFindSheets || []).forEach(function(kept) {
    try {
      kept[0].adoptedStyleSheets = kept[0].adoptedStyleSheets.filter(function(sheet) { return sheet !== kept[1]; });
    } catch (e) {}
  });
  scopes().concat([document]).forEach(function(scope) {
    try { clearIn(scope); } catch (e) {}
  });
  choose([]);
  window.tigerduckFindRuns = [];
  window.tigerduckFindMatches = [];
  window.tigerduckFindDocs = [];
  window.tigerduckFindRoots = [];
  window.tigerduckFindSheets = [];
  window.tigerduckFindLight = null;
  window.tigerduckFindCurrent = -1;
  return 0;
}
function styleOf(node) {
  return node.ownerDocument.defaultView.getComputedStyle(node);
}
function blockOf(element) {
  var body = element.ownerDocument.body;
  while (element && element !== body && /^(inline|contents)$/.test(styleOf(element).display)) element = up(element);
  return element || body;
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
// The box scrolls with the page; a scrolled frame, a scrolled box in a shadow root or a new layout
// moves the match under it.
function listen(target) {
  if (target.tigerduckFindListens) return;
  target.tigerduckFindListens = true;
  target.addEventListener('scroll', spotlight, true);
  if (target.nodeType === undefined) target.addEventListener('resize', spotlight);
}
// Null once the walk has taken longer than `budget` milliseconds: the search finds nothing then.
function texts() {
  clear();
  var runs = [], docs = [], roots = [], started = performance.now(), run = null, block = null;
  function take(node) {
    var nodeBlock = blockOf(up(node));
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
  function accept(node) {
    if (performance.now() - started > budget) throw late;
    if (node.nodeType === Node.ELEMENT_NODE) {
      var display = styleOf(node).display;
      // Nothing under it shows, a block inside included.
      if (display === 'none') return NodeFilter.FILTER_REJECT;
      if (node.localName === 'iframe' || node.localName === 'frame') {
        run = null;
        // Another site's frame has no document this page may read, and is left out.
        var inner = null;
        try { inner = shows(node) ? node.contentDocument : null; } catch (e) {}
        if (inner && docs.indexOf(inner) < 0) walkDocument(inner);
        run = null;
        return NodeFilter.FILTER_REJECT;
      }
      var skipped = node.isContentEditable || node.matches('script, style, noscript, textarea, select, template, svg');
      // The walk never stops at an element, so one that shows between two texts ends the run here.
      if (skipped || node.localName === 'br' || !/^(inline|contents)$/.test(display)) run = null;
      if (skipped) return NodeFilter.FILTER_REJECT;
      // An open shadow root is what shows of its host; its own children show where its slots put them.
      if (node.shadowRoot) {
        roots.push(node.shadowRoot);
        listen(node.shadowRoot);
        walk(node.shadowRoot);
        return NodeFilter.FILTER_REJECT;
      }
      // A slot shows what is put in it, or its own content where nothing is.
      var assigned = node.localName === 'slot' && node.assignedNodes ? node.assignedNodes({ flatten: true }) : [];
      if (assigned.length) {
        assigned.forEach(function(child) {
          var kind = accept(child);
          if (kind === NodeFilter.FILTER_ACCEPT && child.nodeType === Node.TEXT_NODE) take(child);
          if (kind === NodeFilter.FILTER_SKIP) walk(child);
        });
        return NodeFilter.FILTER_REJECT;
      }
      return NodeFilter.FILTER_SKIP;
    }
    if (node.nodeType !== Node.TEXT_NODE) return NodeFilter.FILTER_REJECT;
    var parent = up(node);
    if (!parent || styleOf(parent).visibility !== 'visible') return NodeFilter.FILTER_REJECT;
    while (parent && styleOf(parent).display === 'contents') parent = up(parent);
    if (!parent || parent.getClientRects().length === 0) return NodeFilter.FILTER_REJECT;
    return NodeFilter.FILTER_ACCEPT;
  }
  function walk(root) {
    var walker = (root.ownerDocument || root).createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, { acceptNode: accept });
    while (walker.nextNode()) take(walker.currentNode);
  }
  function walkDocument(doc) {
    if (!doc.body) return;
    docs.push(doc);
    listen(doc.defaultView);
    walk(doc.body);
  }
  try {
    walkDocument(document);
  } catch (e) {
    if (e !== late) throw e;
    window.tigerduckFindDocs = docs;
    window.tigerduckFindRoots = roots;
    return null;
  }
  window.tigerduckFindDocs = docs;
  window.tigerduckFindRoots = roots;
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
// In a constructed sheet where there is one, which no content security policy refuses, the
// document's or a shadow root's, as a document's style does not reach into a shadow root. The
// WebView darkens a light page's text but not a highlight's background: there the highlights are
// dark, under light text.
function addStyle(scope) {
  var doc = scope.nodeType === Node.DOCUMENT_NODE ? scope : scope.ownerDocument;
  var colors = dark ? ['#FFF', '#6B5200', '#B06A00'] : ['#000', '#FFE8A3', '#FFB340'];
  var css = '::highlight(' + all + ') { color: ' + colors[0] + '; background-color: ' + colors[1] + ' } '
    + '::highlight(' + shown + ') { color: ' + colors[0] + '; background-color: ' + colors[2] + ' }';
  try {
    var sheet = new doc.defaultView.CSSStyleSheet();
    sheet.replaceSync(css);
    scope.adoptedStyleSheets = scope.adoptedStyleSheets.concat([sheet]);
    (window.tigerduckFindSheets = window.tigerduckFindSheets || []).push([scope, sheet]);
    return;
  } catch (e) {}
  var style = doc.createElement('style');
  style.setAttribute(marker, '');
  style.textContent = css;
  (scope === doc ? doc.head || doc.documentElement : scope).appendChild(style);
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
function mark() {
  var runs = window.tigerduckFindRuns || [];
  var matches = ranges.map(function(found) { return piecesOf(found, runs); }).filter(function(pieces) { return pieces.length; });
  if (highlights && matches.length) {
    scopes().forEach(addStyle);
    paint(all, [].concat.apply([], matches), 0);
  }
  window.tigerduckFindMatches = matches;
  return matches.length;
}
// The current match's pieces the page still shows: a piece whose text it replaced is collapsed.
function current() {
  var pieces = (window.tigerduckFindMatches || [])[window.tigerduckFindCurrent] || [];
  return pieces.filter(function(range) { return !range.collapsed; });
}
// With no highlight API, the current match is its document's selection, which changes no text;
// the one find made last goes first. A selection cannot span two trees, as a match from a shadow
// root's text into text slotted into it does: its longest part in one tree is selected then, so the
// current match always shows. Gives the range selected, for the page to be moved to.
function choose(pieces) {
  var made = window.tigerduckFindSelected;
  window.tigerduckFindSelected = null;
  if (made) {
    try { made.removeAllRanges(); } catch (e) {}
  }
  var range = null, longest = -1;
  for (var i = 0; i < pieces.length; i++) {
    // Pieces running on in one tree.
    var j = i;
    while (j + 1 < pieces.length && pieces[j + 1].startContainer.getRootNode() === pieces[i].startContainer.getRootNode()) j++;
    var part = pieces[i].startContainer.ownerDocument.createRange();
    part.setStart(pieces[i].startContainer, pieces[i].startOffset);
    part.setEnd(pieces[j].endContainer, pieces[j].endOffset);
    if (part.toString().length > longest) {
      range = part;
      longest = part.toString().length;
    }
    i = j;
  }
  var selection = range && range.startContainer.ownerDocument.defaultView.getSelection();
  if (!selection) return range;
  selection.removeAllRanges();
  selection.addRange(range);
  window.tigerduckFindSelected = selection;
  return range;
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
// Centered in each box that scrolls it, from the innermost out, shadow roots' hosts and all; then a
// probe in its place, which the page's own scrollIntoView centers in the page, frames and all.
// Across, only a match out of view moves.
function centre(range) {
  var r = range.getBoundingClientRect(), rect = [r.left, r.top, r.right, r.bottom];
  var doc = range.startContainer.ownerDocument, view = doc.defaultView;
  for (var box = up(range.startContainer); box && box !== doc.body && box !== doc.documentElement; box = up(box)) {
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
  var pieces = current(), moveTo = pieces[0];
  if (highlights) paint(shown, pieces, 1); else moveTo = choose(pieces);
  if (moveTo) centre(moveTo);
  spotlight();
  return pieces.length ? 1 : 0;
}
if (action === 'texts') return texts();
if (action === 'mark') return mark();
if (action === 'select') return select();
return clear();"""
}
