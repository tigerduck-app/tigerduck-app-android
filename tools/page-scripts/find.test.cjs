// Find in page's script (app/.../browser/BrowserFindScript.kt), run in jsdom: the texts it collects,
// the highlights it paints without touching the page's text, its <mark> fallback for a WebView with
// no CSS Custom Highlight API, and what clearing leaves. jsdom lays nothing out and has no
// highlight API, so both are stood in for: every element has a box, a range's box is a fixed one,
// and CSS.highlights is a Map of Sets. What needs a real WebView (painting, the darkened colors,
// the scroll) is left to a device. The script is the one Kotlin generates: PageScriptsExport, in
// :app's unit tests, writes it to app/build/page-scripts.
// Run: npm ci --prefix tools/page-scripts, then
// node tools/page-scripts/find.test.cjs app/build/page-scripts
const path = require('path');
const fs = require('fs');
const { JSDOM } = require('jsdom');
const [scriptsDir] = process.argv.slice(2);
const script = fs.readFileSync(path.join(scriptsDir, 'find.js'), 'utf8');

let failures = 0, passes = 0;
function expect(label, actual, expected) {
  const a = JSON.stringify(actual), e = JSON.stringify(expected);
  if (a === e) { passes++; console.log('pass', label); } else { failures++; console.log('FAIL', label, 'got', a, 'expected', e); }
}

/** A window laid out as far as find asks, with the highlight API or, for an old WebView, without. */
function standIns(w, highlights) {
  w.Element.prototype.getClientRects = function () { return [{}]; };
  // A box as wide and as tall as the element's own style says, or of some size.
  w.Element.prototype.getBoundingClientRect = function () {
    const width = this.style.width === '' ? 100 : parseFloat(this.style.width);
    const height = this.style.height === '' ? 50 : parseFloat(this.style.height);
    return { left: 0, top: 0, right: width, bottom: height, width, height };
  };
  w.Range.prototype.getBoundingClientRect = function () { return { left: 10, top: 20, right: 60, bottom: 40, width: 50, height: 20 }; };
  w.Range.prototype.getClientRects = function () { return [this.getBoundingClientRect()]; };
  w.scrolled = [];
  w.Element.prototype.scrollIntoView = function () { w.scrolled.push(this); };
  w.scrollBy = function () {};
  if (highlights) {
    w.eval('window.Highlight = class extends Set { constructor() { super(); this.priority = 0; } }; window.CSS = { highlights: new Map() };');
  }
}

/** A page with [body]; inline elements say so, as jsdom has no default style for them. */
function page(body, { highlights = true } = {}) {
  const dom = new JSDOM(`<!doctype html><head><style>b, i, span, a, em { display: inline }</style></head><body>${body}</body>`,
    { url: 'https://moodle2.ntust.edu.tw/course/view.php?id=1', runScripts: 'outside-only' });
  const w = dom.window;
  standIns(w, highlights);
  w.eval(script);
  w.find = (action, ranges = [], index = 0, dark = false) => w.eval(`tigerduckFind('${action}', ${JSON.stringify(ranges)}, ${index}, 500, ${dark})`);
  return w;
}

/** Every match of [pattern] in the page's texts, as the app's matcher hands them to mark. */
function search(w, pattern, dark = false) {
  const texts = w.find('texts');
  const ranges = [];
  texts.forEach((text, run) => {
    for (const m of text.matchAll(new RegExp(pattern, 'gi'))) if (m[0].length) ranges.push([run, m.index, m.index + m[0].length]);
  });
  return { texts, ranges, marked: w.find('mark', ranges, 0, dark) };
}

const shownText = (w, name) => [...(w.CSS.highlights.get(name) || [])].map((range) => range.toString());

{
  const w = page('<p>Week <b>one</b>: HW1 due</p><p>hw22 <span>due</span> soon</p><textarea>HW5</textarea><p hidden>HW9</p>');
  const before = w.document.body.innerHTML;
  const { texts, marked } = search(w, 'hw\\d+');
  expect('texts: a phrase split by formatting is one run; editable and hidden text is left out', texts, ['Week one: HW1 due', 'hw22 due soon']);
  expect('every match is marked', marked, 2);
  expect('every match in one highlight', shownText(w, 'tigerduck-find'), ['HW1', 'hw22']);
  w.find('select', [], 1);
  expect('the current match in a highlight of its own, over the others', [shownText(w, 'tigerduck-find-current'), (w.CSS.highlights.get('tigerduck-find-current') || {}).priority], [['hw22'], 1]);
  expect('the page around it is dimmed', !!w.document.querySelector('[data-tigerduck-find-light]'), true);
  expect("marking and selecting leave the page's text and elements as they were", w.document.body.innerHTML, before);
  w.find('clear');
  expect('clearing takes the highlights, their style and the dimming away', [w.CSS.highlights.size, w.document.querySelectorAll('[data-tigerduck-find], [data-tigerduck-find-light]').length], [0, 0]);
  expect('and leaves the page as it was', w.document.body.innerHTML, before);
}

{
  // A page script that keeps a text node and changes it while find is on.
  const w = page('<p>hello world</p>');
  const kept = w.document.querySelector('p').firstChild;
  search(w, 'world');
  w.find('select', [], 0);
  kept.data = 'goodbye';
  w.find('clear');
  expect("a text node the page keeps and changes while find is on keeps its new text", w.document.querySelector('p').textContent, 'goodbye');
}

{
  const w = page('<p>hello world</p>');
  const kept = w.document.querySelector('p').firstChild;
  search(w, 'world');
  kept.data = 'goodbye';
  w.scrolled.length = 0;
  expect('a match whose text the page replaced is no current match', w.find('select', [], 0), 0);
  expect('and neither dims nor moves the page', [!!w.document.querySelector('[data-tigerduck-find-light]'), w.scrolled.length], [false, 0]);
}

{
  // A same-origin frame, as old school sites have, with one of its own; and one from another site,
  // whose document the page cannot read.
  const w = page('<p>outside needle</p><iframe id="same"></iframe><iframe id="other"></iframe><p>after</p>');
  const frame = w.document.getElementById('same');
  standIns(frame.contentWindow, true);
  frame.contentDocument.body.innerHTML = '<p>unique-needle in a frame</p><iframe id="inner"></iframe>';
  const inner = frame.contentDocument.getElementById('inner');
  standIns(inner.contentWindow, true);
  inner.contentDocument.body.innerHTML = '<p>needle, deeper</p>';
  const other = w.document.getElementById('other');
  standIns(other.contentWindow, true);
  other.contentDocument.body.innerHTML = '<p>needle elsewhere</p>';
  Object.defineProperty(other, 'contentDocument', { get: () => null });
  const before = frame.contentDocument.body.innerHTML;
  const { texts, marked } = search(w, 'needle');
  expect("a same-origin frame's text is searched where the frame is, its frames' too; another site's is not", texts,
    ['outside needle', 'unique-needle in a frame', 'needle, deeper', 'after']);
  expect("each frame's matches are highlighted in its own document", [marked, shownText(w, 'tigerduck-find'), shownText(frame.contentWindow, 'tigerduck-find'), shownText(inner.contentWindow, 'tigerduck-find')],
    [3, ['needle'], ['needle'], ['needle']]);
  w.find('select', [], 1);
  expect("the current match in a frame is that frame's current highlight, and no other's",
    [shownText(frame.contentWindow, 'tigerduck-find-current'), shownText(w, 'tigerduck-find-current')], [['needle'], []]);
  expect('the frame is dimmed around it', !!frame.contentDocument.querySelector('[data-tigerduck-find-light]'), true);
  expect('the match is centered, the frame and the page with it', w.scrolled.length + frame.contentWindow.scrolled.length, 1);
  w.find('select', [], 2);
  expect('a match in a frame in a frame', [shownText(inner.contentWindow, 'tigerduck-find-current'), shownText(frame.contentWindow, 'tigerduck-find-current'),
    !!frame.contentDocument.querySelector('[data-tigerduck-find-light]')], [['needle'], [], false]);
  w.find('clear');
  expect("clearing takes every frame's highlights, style and dimming away", [frame.contentWindow.CSS.highlights.size, inner.contentWindow.CSS.highlights.size,
    frame.contentDocument.querySelectorAll('[data-tigerduck-find], [data-tigerduck-find-light]').length], [0, 0, 0]);
  expect("and leaves the frame's text as it was", frame.contentDocument.body.innerHTML, before);
}

{
  // Frames no one sees: hidden, in something hidden, of no size, or not rendered at all.
  const w = page('<p>needle outside</p><iframe id="hidden" style="visibility: hidden"></iframe>'
    + '<div style="visibility: hidden"><iframe id="inside"></iframe></div><iframe id="flat" style="width: 300px; height: 0px"></iframe>'
    + '<iframe id="unrendered"></iframe><iframe id="shown"></iframe>');
  for (const id of ['hidden', 'inside', 'flat', 'unrendered', 'shown']) {
    const frame = w.document.getElementById(id);
    standIns(frame.contentWindow, true);
    frame.contentDocument.body.innerHTML = `<p>needle in ${id}</p>`;
  }
  w.document.getElementById('unrendered').checkVisibility = () => false;
  const { texts } = search(w, 'needle');
  expect('a frame no one sees is not searched, as text no one sees is not', texts, ['needle outside', 'needle in shown']);
}

{
  // A page made of frames, with no body of its own; an old WebView, whose selection is each frame's own.
  const dom = new JSDOM('<!doctype html><frameset cols="50%,50%"><frame><frame></frameset>', { url: 'https://moodle2.ntust.edu.tw/', runScripts: 'outside-only' });
  const w = dom.window;
  standIns(w, false);
  w.eval(script);
  w.find = (action, ranges = [], index = 0) => w.eval(`tigerduckFind('${action}', ${JSON.stringify(ranges)}, ${index}, 500, false)`);
  const frames = [...w.document.querySelectorAll('frame')];
  frames.forEach((frame, i) => { standIns(frame.contentWindow, false); frame.contentDocument.body.innerHTML = `<p>menu ${i}: HW${i}</p>`; });
  const { texts, marked } = search(w, 'hw\\d');
  expect("a frameset's frames are searched", [texts, marked], [['menu 0: HW0', 'menu 1: HW1'], 2]);
  w.find('select', [], 1);
  expect('the current match is the selection in its own frame', frames.map((frame) => frame.contentWindow.getSelection().toString()), ['', 'HW1']);
  w.find('clear');
  expect("clearing leaves each frame's text as it was, and no selection", frames.map((frame) => [frame.contentDocument.body.innerHTML, frame.contentWindow.getSelection().rangeCount]),
    [['<p>menu 0: HW0</p>', 0], ['<p>menu 1: HW1</p>', 0]]);
}

{
  // The WebView darkens a light page's text but not a highlight's background: there the matches are
  // dark, under light text, and a page it does not darken keeps the light ones under dark text.
  const styleOf = (w) => w.document.querySelector('style[data-tigerduck-find]').textContent;
  const light = page('<p>HW1 and hw2</p>');
  search(light, 'hw\\d');
  expect('on a page drawn as it is, light highlights under dark text', styleOf(light),
    '::highlight(tigerduck-find) { color: #000; background-color: #FFE8A3 } ::highlight(tigerduck-find-current) { color: #000; background-color: #FFB340 }');
  const darkened = page('<p>HW1 and hw2</p>');
  search(darkened, 'hw\\d', true);
  expect('on a page the WebView darkens, dark highlights under light text', styleOf(darkened),
    '::highlight(tigerduck-find) { color: #FFF; background-color: #6B5200 } ::highlight(tigerduck-find-current) { color: #FFF; background-color: #B06A00 }');
}

{
  // An old WebView, with no highlight API: nothing is wrapped, and the current match is the page's selection.
  const w = page('<p>Week <b>one</b>: HW1 due, hw2</p>', { highlights: false });
  const before = w.document.body.innerHTML;
  const { marked } = search(w, 'hw\\d');
  expect('without the highlight API every match still counts', marked, 2);
  w.find('select', [], 1);
  expect('the current match is the selection, the page dimmed around it', [w.getSelection().toString(), !!w.document.querySelector('[data-tigerduck-find-light]')], ['hw2', true]);
  w.find('select', [], 0);
  expect('next and previous move the selection', w.getSelection().toString(), 'HW1');
  expect("and the page's text and elements stay as they were", w.document.body.innerHTML, before);
  w.find('clear');
  expect('clearing takes the selection and the dimming away', [w.getSelection().rangeCount, !!w.document.querySelector('[data-tigerduck-find-light]')], [0, false]);
}

{
  // A page script keeps a text node and changes it while find is on, in a WebView with no highlight API.
  const w = page('<p>hello world</p>', { highlights: false });
  const kept = w.document.querySelector('p').firstChild;
  search(w, 'world');
  w.find('select', [], 0);
  kept.data = 'goodbye';
  w.find('clear');
  expect('with no highlight API too, a node the page changes keeps its new text', w.document.querySelector('p').textContent, 'goodbye');
}

{
  // With no highlight API, a match that runs from a shadow root's text into text slotted into it: one
  // selection cannot span the two trees, so the longer part shows, and is the one centered.
  const w = page('<p>find the <x-card id="card">edle here</x-card></p>', { highlights: false });
  const shadow = w.document.getElementById('card').attachShadow({ mode: 'open' });
  shadow.innerHTML = '<span style="display: inline">ne<slot style="display: contents"></slot></span>';
  w.document.getElementById('card').style.display = 'inline';
  const { texts, marked } = search(w, 'needle');
  expect('the match runs across the two trees', [texts, marked], [['find the needle here'], 1]);
  w.scrolled.length = 0;
  w.find('select', [], 0);
  expect('the current match shows: its longer part in one tree is the selection', w.getSelection().toString(), 'edle');
  expect('and the page is moved to it', w.scrolled.length, 1);
}

{
  // A big flat page, and a budget spent at once: the walk stops outright rather than going on to
  // turn down every node left.
  const w = page('<p>x</p>'.repeat(3000));
  let visits = 0;
  const create = w.document.createTreeWalker.bind(w.document);
  w.document.createTreeWalker = (root, what, filter) => create(root, what, { acceptNode: (node) => { visits++; return filter.acceptNode(node); } });
  let now = 0;
  Object.defineProperty(w.performance, 'now', { value: () => (now += 1) });
  expect('past its budget the walk gives nothing', w.eval("tigerduckFind('texts', [], 0, 5, false)"), null);
  expect('and stops where the budget ran out', visits < 20, true);
}

{
  // Web components: an open shadow root's text is searched where it shows, text slotted into it where
  // its slot is; a closed one's cannot be reached.
  const w = page('<p>before needle</p><x-card id="card">needle slotted</x-card><x-closed id="closed"></x-closed><p>after</p>');
  const shadow = w.document.getElementById('card').attachShadow({ mode: 'open' });
  shadow.innerHTML = '<div style="display: block">needle inside <slot style="display: contents"></slot></div>';
  w.document.getElementById('closed').attachShadow({ mode: 'closed' }).innerHTML = '<p>needle closed</p>';
  const { texts, marked } = search(w, 'needle');
  expect("an open shadow root's text is searched, slotted text where its slot is", texts, ['before needle', 'needle inside needle slotted', 'after']);
  expect('and highlighted, its style in the shadow root too', [marked, shownText(w, 'tigerduck-find'), !!shadow.querySelector('style[data-tigerduck-find]')],
    [3, ['needle', 'needle', 'needle'], true]);
  w.find('select', [], 1);
  expect('a match in a shadow root is the current one there', shownText(w, 'tigerduck-find-current'), ['needle']);
  w.find('clear');
  expect("clearing takes the shadow root's style away too", [w.CSS.highlights.size, !!shadow.querySelector('style[data-tigerduck-find]')], [0, false]);
}

console.log(`${passes} passed, ${failures} failed`);
process.exit(failures ? 1 : 0);
