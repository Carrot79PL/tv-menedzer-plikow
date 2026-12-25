// Offline viewer for office documents. The type is recognised by content, not by the file name.
import { renderAsync } from 'docx-preview';
import JSZip from 'jszip';
import * as XLSX from 'xlsx';
import * as cptable from 'xlsx/dist/cpexcel.full.mjs';
import { PptxViewer, RECOMMENDED_ZIP_LIMITS } from '@aiden0z/pptx-renderer';
XLSX.set_cptable(cptable);

const $ = id => document.getElementById(id);
const view = $('view'), page = $('page'), tabs = $('tabs'), msg = $('msg');
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
class Plain extends Error {}   // a message meant for the person watching

let mode = 'text', zooms = [1.18, 1.55, 0.6], zoom = 0, wide = 794, book, sheet = 0, show, slides = 0, slide = 0;

function status(t) { try { window.TV.status(t); } catch (e) {} }
function applyZoom(keep) {
  const at = keep ? view.scrollTop / (page.scrollHeight * (page.style.zoom || 1)) : 0;
  page.style.zoom = zooms[zoom];
  view.scrollLeft = Math.max(0, (view.scrollWidth - view.clientWidth) / 2);
  if (keep) view.scrollTop = at * page.scrollHeight * zooms[zoom];
  tellPage();
}
const sheets = () => [...page.querySelectorAll('section.docx, .slide')];
function pageAt() { const top = view.getBoundingClientRect().top + 60; const l = sheets(); let n = 0; l.forEach((s, i) => { if (s.getBoundingClientRect().top <= top) n = i; }); return [n, l.length]; }
function tellPage() {
  if (mode !== 'text') return;
  const [n, all] = pageAt();
  if (all > 1) return status(`Strona ${n + 1} z ${all}`);
  const h = view.scrollHeight - view.clientHeight;
  status(h > 0 ? Math.round(100 * view.scrollTop / h) + '%' : '');
}

window.nav = (key, repeat) => {
  const go = (x, y) => view.scrollBy({ left: x, top: y, behavior: repeat ? 'instant' : 'smooth' });
  if (mode === 'show') {
    const n = key === 'left' || key === 'up' ? slide - 1 : slide + 1;
    if (n >= 0 && n < slides) { slide = n; Promise.resolve(show.goToSlide(n)).catch(() => {}); status(`Slajd ${n + 1} z ${slides}`); }
    return;
  }
  if (mode === 'sheet') {
    if (key === 'ok') { if (book.SheetNames.length > 1) { sheet = (sheet + 1) % book.SheetNames.length; drawSheet(); } return; }
    return go(key === 'left' ? -260 : key === 'right' ? 260 : 0, key === 'up' ? -200 : key === 'down' ? 200 : 0);
  }
  if (key === 'ok') { zoom = (zoom + 1) % zooms.length; return applyZoom(true); }
  if (key === 'up' || key === 'down') go(0, key === 'up' ? -190 : 190);
  else {
    const l = sheets(), [n] = pageAt(), t = l[n + (key === 'left' ? -1 : 1)];
    if (t) view.scrollTop += t.getBoundingClientRect().top - view.getBoundingClientRect().top - 10; else go(0, (key === 'left' ? -1 : 1) * view.clientHeight * .9);
  }
  setTimeout(tellPage, repeat ? 0 : 350);
};

// ------------------------------------------------------------------ Word
async function docx(buf) {
  const styles = el('div'); document.body.prepend(styles);
  await renderAsync(buf, page, styles, { renderAltChunks: false, ignoreLastRenderedPageBreak: false, experimental: true, useBase64URL: false });
  const s = page.querySelector('section.docx'); if (s) wide = s.offsetWidth || wide;
  const fit = view.clientWidth / wide; zooms = [Math.min(fit * .97, 1.5), Math.min(fit * 1.3, 2.2), Math.min(1, view.clientHeight / ((s && s.offsetHeight) || 1123) )];
}
function paper(note) { const p = el('div', 'paper'); if (note) p.append(el('div', 'note', note)); page.append(p); return p; }
const SIMPLE = 'Uproszczony podgląd starszego formatu: sam tekst, bez grafiki i dokładnego układu.';

function doc(cfb) {
  const f = XLSX.CFB.find(cfb, 'WordDocument').content, b = Uint8Array.from(f), v = new DataView(b.buffer);
  const flags = v.getUint16(0x0A, true);
  if (flags & 0x100) throw new Plain('Ten dokument jest zabezpieczony hasłem.');
  const ts = XLSX.CFB.find(cfb, flags & 0x200 ? '1Table' : '0Table');
  if (!ts || v.getUint16(2, true) < 0xC1) throw new Plain('To zbyt stara wersja formatu Word.');
  const t = Uint8Array.from(ts.content), d = new DataView(t.buffer);
  let i = v.getUint32(0x1A2, true); const end = i + v.getUint32(0x1A6, true);
  while (i < end && t[i] === 1) i += 3 + d.getUint16(i + 1, true);
  if (t[i] !== 2) throw new Plain('Nie udało się odczytać tekstu tego dokumentu.');
  const len = d.getUint32(i + 1, true), n = (len - 4) / 12, cp = i + 5, pcd = cp + 4 * (n + 1), left0 = v.getUint32(0x4C, true);
  let text = '', left = left0; const u16 = new TextDecoder('utf-16le'), ansi = new TextDecoder('windows-1252');
  for (let k = 0; k < n && left > 0; k++) {
    const chars = Math.min(left, d.getUint32(cp + 4 * k + 4, true) - d.getUint32(cp + 4 * k, true)), fc = d.getUint32(pcd + 8 * k + 2, true);
    text += fc & 0x40000000 ? ansi.decode(b.subarray((fc & 0x3FFFFFFF) / 2, (fc & 0x3FFFFFFF) / 2 + chars)) : u16.decode(b.subarray(fc, fc + 2 * chars));
    left -= chars;
  }
  // Fields keep their result only; a cell ends with \x07 and a row with one more.
  let out = '', depth = [], c;
  for (c of text) { if (c === '\x13') depth.push(true); else if (c === '\x14') depth[depth.length - 1] = false; else if (c === '\x15') depth.pop(); else if (!depth.includes(true)) out += c; }
  const p = paper(SIMPLE);
  out.replace(/\x07\x07/g, '\r').replace(/\x07/g, '\t').replace(/\x0b/g, '\n').replace(/\x0c/g, '\r').replace(/\x1e/g, '-').replace(/[\x00-\x08\x0e-\x1f]/g, '')
    .split('\r').forEach(x => p.append(el('p', '', x || '\u00a0')));
}

const CHARSET = { 0: 1252, 77: 10000, 161: 1253, 162: 1254, 177: 1255, 178: 1256, 186: 1257, 204: 1251, 238: 1250 };
function rtf(s) {
  const fonts = {}; let ansi = 1252, m;
  if ((m = /\\ansicpg(\d+)/.exec(s))) ansi = +m[1];
  for (const x of s.matchAll(/\{\\f(\d+)[^{}]*?\\fcharset(\d+)/g)) fonts[x[1]] = CHARSET[x[2]] || ansi;
  const dec = {}, decode = (cp, bytes) => { try { return (dec[cp] ||= new TextDecoder('windows-' + cp)).decode(Uint8Array.from(bytes)); } catch (e) { return new TextDecoder('windows-1252').decode(Uint8Array.from(bytes)); } };
  const box = paper(), skip = /^(fonttbl|colortbl|stylesheet|info|pict|object|header[lrf]?|footer[lrf]?|listtable|listoverridetable|rsidtbl|generator|themedata|datastore|latentstyles|xmlnstbl|fldinst|bkmkstart|bkmkend)$/;
  let st = { b: 0, i: 0, u: 0, f: null, uc: 1, off: false }, stack = [], p = el('p'), run = '', bytes = [], eat = 0;
  const cpNow = () => (fonts[st.f] || ansi);
  const flushBytes = () => { if (bytes.length) { run += decode(cpNow(), bytes); bytes = []; } };
  const flush = () => { flushBytes(); if (!run) return; const x = el('span', '', run); if (st.b) x.style.fontWeight = 700; if (st.i) x.style.fontStyle = 'italic'; if (st.u) x.style.textDecoration = 'underline'; p.append(x); run = ''; };
  const para = () => { flush(); if (!p.hasChildNodes()) p.textContent = '\u00a0'; box.append(p); p = el('p'); };
  const re = /\\([a-z]+)(-?\d+)? ?|\\'([0-9a-f]{2})|\\([^a-z])|([{}])|[\r\n]+|([^\\{}\r\n]+)/gi;
  while ((m = re.exec(s))) {
    if (m[5] === '{') { flush(); stack.push({ ...st }); }
    else if (m[5] === '}') { flush(); st = stack.pop() || st; }
    else if (st.off) { continue; }
    else if (m[1]) {
      const w = m[1].toLowerCase(), n = m[2] === undefined ? 1 : +m[2];
      if (skip.test(w)) { flush(); st.off = true; }
      else if (w === 'par' || w === 'sect' || w === 'page' || w === 'row') para();
      else if (w === 'line') { flushBytes(); run += '\n'; } else if (w === 'tab' || w === 'cell') { flushBytes(); run += '\t'; }
      else if (w === 'b' || w === 'i') { flush(); st[w] = n; } else if (w === 'ul') { flush(); st.u = n; } else if (w === 'ulnone') { flush(); st.u = 0; }
      else if (w === 'plain') { flush(); st.b = st.i = st.u = 0; } else if (w === 'f') { flush(); st.f = String(n); } else if (w === 'uc') st.uc = n;
      else if (w === 'u') { flushBytes(); run += String.fromCharCode(n < 0 ? n + 65536 : n); eat = st.uc; }
      else { const q = { emdash: '—', endash: '–', bullet: '•', lquote: '‘', rquote: '’', ldblquote: '“', rdblquote: '”' }[w]; if (q) { flushBytes(); run += q; } }
    } else if (m[3]) { if (eat) eat--; else bytes.push(parseInt(m[3], 16)); }
    else if (m[4]) { if (m[4] === '*') { flush(); st.off = true; } else { flushBytes(); run += m[4] === '~' ? '\u00a0' : m[4] === '_' ? '-' : /[\\{}]/.test(m[4]) ? m[4] : ''; } }
    else if (m[6]) { flushBytes(); let x = m[6]; if (eat) { const k = Math.min(eat, x.length); x = x.slice(k); eat -= k; } run += x; }
  }
  para();
}

// ------------------------------------------------------------------ Excel
// Excel stores the file without the language; this shows numbers the way a Polish Excel does.
function polish(c) {
  const w = c.w ?? (c.v == null ? '' : String(c.v));
  const m = /^(\d{1,2})\/(\d{1,2})\/\d{2}$/.exec(w);   // the system's short date
  if (m && (c.t === 'n' || c.t === 'd') && (!c.z || /^m\/d\/yy$/i.test(c.z))) {
    const y = c.v instanceof Date ? c.v.getFullYear() : (XLSX.SSF.parse_date_code(c.v, { date1904: !!book.Workbook?.WBProps?.date1904 }) || {}).y;
    if (y) return `${m[2].padStart(2, '0')}.${m[1].padStart(2, '0')}.${y}`;
  }
  return c.t === 'n' && /^[\s(-]*(\d{1,3}(,\d{3})+|\d+)(\.\d+)?(E[+-]?\d+)?[)\s]*(%|zł|€)?\s*$/.test(w) ? w.replace(/,/g, '\u00a0').replace('.', ',') : w;
}
function drawSheet() {
  const ws = book.Sheets[book.SheetNames[sheet]]; page.replaceChildren();
  tabs.replaceChildren(...book.SheetNames.map((n, i) => el('span', i === sheet ? 'on' : '', n)));
  tabs.children[sheet].scrollIntoView({ inline: 'center' });
  view.scrollTo(0, 0);
  status(`Arkusz ${sheet + 1} z ${book.SheetNames.length}`);
  if (!ws || !ws['!ref']) { page.append(el('p', '', '  Ten arkusz jest pusty')); return; }
  const r = XLSX.utils.decode_range(ws['!ref']), rows = Math.min(r.e.r, 1999), cols = Math.min(r.e.c, 99);
  const merges = new Map(), hide = new Set();
  for (const m of ws['!merges'] || []) { merges.set(m.s.r + ',' + m.s.c, m); if ((m.e.r - m.s.r) * (m.e.c - m.s.c) < 1e5) for (let y = m.s.r; y <= Math.min(m.e.r, rows); y++) for (let x = m.s.c; x <= Math.min(m.e.c, cols); x++) if (y !== m.s.r || x !== m.s.c) hide.add(y + ',' + x); }
  const t = el('table', 'xl'), head = el('tr'), th = el('thead'), tb = el('tbody'); head.append(el('th'));
  for (let x = 0; x <= cols; x++) { const h = el('th', '', XLSX.utils.encode_col(x)), w = (ws['!cols'] || [])[x]; h.style.minWidth = Math.max(48, Math.min(420, (w && (w.wpx || (w.wch || 8) * 7)) || 64)) + 'px'; head.append(h); }
  th.append(head);
  for (let y = 0; y <= rows; y++) {
    const tr = el('tr'); tr.append(el('th', '', y + 1));
    for (let x = 0; x <= cols; x++) {
      if (hide.has(y + ',' + x)) continue;
      const c = ws[XLSX.utils.encode_cell({ r: y, c: x })], td = el('td', c && (c.t === 'n' || c.t === 'd') ? 'n' : '', c ? polish(c) : '');
      const m = merges.get(y + ',' + x); if (m) { td.rowSpan = Math.min(m.e.r, rows) - y + 1; td.colSpan = Math.min(m.e.c, cols) - x + 1; }
      tr.append(td);
    }
    tb.append(tr);
  }
  t.append(th, tb); page.append(t);
  if (r.e.r > rows || r.e.c > cols) page.append(el('p', '', `  Pokazano pierwsze ${rows + 1} wierszy i ${cols + 1} kolumn.`));
}
function excel(data, opt) {
  try { book = XLSX.read(data, { cellHTML: false, cellFormula: false, bookVBA: false, sheetRows: 2001, cellNF: true, ...opt }); }
  catch (e) { if (/password|encrypt/i.test(e.message)) throw new Plain('Ten arkusz jest zabezpieczony hasłem.'); throw e; }
  mode = 'sheet'; document.body.className = 'sheet'; drawSheet();
}

// ------------------------------------------------------------------ PowerPoint
async function pptx(buf) {
  mode = 'show'; document.body.className = 'show';
  const h = view.clientHeight; page.style.cssText = `width:${view.clientWidth}px;height:${h}px;display:flex;align-items:center;justify-content:center`;
  const box = el('div'); page.append(box);
  let ratio = 16 / 9;
  try { const x = await (await JSZip.loadAsync(buf)).file('ppt/presentation.xml').async('string'); const m = /<p:sldSz[^>]*>/.exec(x)[0]; ratio = +/cx="(\d+)"/.exec(m)[1] / +/cy="(\d+)"/.exec(m)[1]; } catch (e) {}
  box.style.width = Math.floor(Math.min(view.clientWidth, h * ratio)) + 'px';
  show = await PptxViewer.open(buf, box, { renderMode: 'slide', zipLimits: RECOMMENDED_ZIP_LIMITS, pdfjs: false, lazyMedia: true, lazySlides: true });
  slides = show.slideCount || 1; status(`Slajd 1 z ${slides}`);
}
function ppt(cfb) {
  const b = Uint8Array.from(XLSX.CFB.find(cfb, 'PowerPoint Document').content), v = new DataView(b.buffer), outline = [], own = [];
  const u16 = new TextDecoder('utf-16le'), ansi = new TextDecoder('windows-1252');
  const walk = (i, end, sink, deep) => {
    while (i + 8 <= end) {
      const ver = v.getUint16(i, true), type = v.getUint16(i + 2, true), z = Math.min(end, i + 8 + v.getUint32(i + 4, true)), a = i + 8;
      let s = sink;
      if (type === 4080 && (ver >> 4) !== 0) { i = z; continue; }           // masters and notes
      if (type === 1008 || type === 1016) { i = z; continue; }
      if (type === 1006) own.push(s = []);
      if (type === 1011) { outline.push(s = sink = []); }
      if (s && type === 4000) s.push(u16.decode(b.subarray(a, z))); else if (s && type === 4008) s.push(ansi.decode(b.subarray(a, z)));
      else if ((ver & 15) === 15 && deep < 30) walk(a, z, s, deep + 1);
      i = z;
    }
  };
  walk(0, b.length, null, 0);
  const n = Math.max(outline.length, own.length); if (!n) throw new Plain('Nie udało się odczytać tekstu tej prezentacji.');
  paperNote(SIMPLE);
  for (let i = 0; i < n; i++) card(i, n, [...new Set([...(outline[i] || []), ...(own[i] || [])])].filter(x => x.trim() && x !== '*').join('\n').replace(/\r|\x0b/g, '\n'));
}
function paperNote(t) { const d = el('div', '', t); d.style.cssText = 'color:#aaa;text-align:center;font-size:12px;padding-top:10px'; page.append(d); }
function card(i, n, text) { const s = el('div', 'slide'); s.append(el('small', '', `Slajd ${i + 1} z ${n}`), document.createTextNode(text)); page.append(s); return s; }

// ------------------------------------------------------------------ OpenDocument, EPUB
const xml = t => new DOMParser().parseFromString(t, 'application/xml');
async function picture(zip, path) {
  const f = zip.file(decodeURIComponent(path).replace(/^\.\//, '')); if (!f) return null;
  const ext = path.split('.').pop().toLowerCase(), type = { svg: 'image/svg+xml', jpg: 'image/jpeg' }[ext] || 'image/' + ext;
  const i = el('img'); i.src = URL.createObjectURL(new Blob([await f.async('uint8array')], { type })); return i;
}
async function odf(zip, slidesToo) {
  const x = xml(await zip.file('content.xml').async('string')), css = {};
  for (const s of x.getElementsByTagName('style:style')) {
    const o = {}, t = s.getElementsByTagName('style:text-properties')[0], p = s.getElementsByTagName('style:paragraph-properties')[0];
    if (t) { if (t.getAttribute('fo:font-weight') === 'bold') o.fontWeight = 700; if (t.getAttribute('fo:font-style') === 'italic') o.fontStyle = 'italic'; const u = t.getAttribute('style:text-underline-style'); if (u && u !== 'none') o.textDecoration = 'underline'; if (/^#[0-9a-f]{6}$/i.test(t.getAttribute('fo:color') || '')) o.color = t.getAttribute('fo:color'); if (/^[\d.]+pt$/.test(t.getAttribute('fo:font-size') || '')) o.fontSize = t.getAttribute('fo:font-size'); }
    if (p && /^(center|end|justify)$/.test(p.getAttribute('fo:text-align') || '')) o.textAlign = p.getAttribute('fo:text-align');
    css[s.getAttribute('style:name')] = o;
  }
  const TAG = { 'text:p': 'p', 'text:h': 'h3', 'text:span': 'span', 'text:a': 'span', 'text:list': 'ul', 'text:list-item': 'li', 'table:table': 'table', 'table:table-row': 'tr', 'table:table-cell': 'td' };
  const walk = async (from, to) => {
    for (const c of from.childNodes) {
      if (c.nodeType === 3) { if (to.nodeName !== 'TABLE' && to.nodeName !== 'TR') to.append(c.data); continue; }
      const n = c.nodeName;
      if (n === 'text:s') to.append('\u00a0'.repeat(Math.min(200, +c.getAttribute('text:c') || 1))); else if (n === 'text:tab') to.append('\t'); else if (n === 'text:line-break') to.append(el('br'));
      else if (n === 'draw:image') { const i = await picture(zip, c.getAttribute('xlink:href') || ''); if (i) to.append(i); }
      else if (/^(text:sequence-decls|text:tracked-changes|office:annotation|presentation:notes|svg:.*|office:forms)$/.test(n)) continue;
      else if (TAG[n]) { const e = el(TAG[n]); Object.assign(e.style, css[c.getAttribute('text:style-name')] || {}); if (n === 'table:table-cell') { e.colSpan = Math.min(100, +c.getAttribute('table:number-columns-spanned') || 1); e.rowSpan = Math.min(1000, +c.getAttribute('table:number-rows-spanned') || 1); } to.append(e); await walk(c, e); if (n === 'text:p' && !e.hasChildNodes()) e.append('\u00a0'); }
      else await walk(c, to);
    }
  };
  if (slidesToo) { const all = [...x.getElementsByTagName('draw:page')]; for (let i = 0; i < all.length; i++) await walk(all[i], card(i, all.length, '')); }
  else await walk(x.getElementsByTagName('office:text')[0], paper());
}
async function epub(zip) {
  const opfPath = xml(await zip.file('META-INF/container.xml').async('string')).getElementsByTagName('rootfile')[0].getAttribute('full-path');
  const opf = xml(await zip.file(opfPath).async('string')), base = opfPath.includes('/') ? opfPath.replace(/[^/]*$/, '') : '', items = {};
  const join = (dir, rel) => { const o = []; for (const s of (dir + decodeURIComponent(rel.split('#')[0])).split('/')) s === '..' ? o.pop() : s && s !== '.' && o.push(s); return o.join('/'); };
  for (const i of opf.getElementsByTagNameNS('*', 'item')) items[i.getAttribute('id')] = i.getAttribute('href');
  const out = paper(), KEEP = /^(P|H[1-6]|SPAN|DIV|SECTION|ARTICLE|B|STRONG|I|EM|U|BR|HR|UL|OL|LI|TABLE|TBODY|THEAD|TR|TD|TH|BLOCKQUOTE|SUP|SUB|PRE|A|FIGURE|FIGCAPTION|SMALL|CITE)$/;
  const copy = async (from, to, dir) => {
    for (const c of from.childNodes) {
      if (c.nodeType === 3) { to.append(c.data.replace(/\s+/g, ' ')); continue; } if (c.nodeType !== 1) continue;
      const n = c.localName.toUpperCase();
      if (n === 'IMG' || n === 'IMAGE') { const i = await picture(zip, join(dir, c.getAttribute('src') || c.getAttribute('xlink:href') || c.getAttribute('href') || '')); if (i) to.append(i); }
      else if (/^(SCRIPT|STYLE|HEAD|TITLE|IFRAME|OBJECT)$/.test(n)) continue;
      else if (KEEP.test(n)) { const e = el(n === 'A' ? 'span' : n); to.append(e); await copy(c, e, dir); } else await copy(c, to, dir);
    }
  };
  for (const r of opf.getElementsByTagNameNS('*', 'itemref')) {
    const href = items[r.getAttribute('idref')]; if (!href) continue; const path = join(base, href), f = zip.file(path); if (!f) continue;
    const d = new DOMParser().parseFromString(await f.async('string'), 'text/html'); await copy(d.body, out, path.replace(/[^/]*$/, ''));
  }
}

// ------------------------------------------------------------------ start
async function open() {
  const buf = await (await fetch('/file')).arrayBuffer(), b = new Uint8Array(buf);
  if (!b.length) throw new Plain('Ten plik jest pusty.');
  const starts = s => [...s].every((c, i) => b[i] === c.charCodeAt(0));
  if (starts('PK')) {
    const zip = await JSZip.loadAsync(buf), type = zip.file('mimetype') ? await zip.file('mimetype').async('string') : '';
    if (zip.file('word/document.xml')) await docx(buf);
    else if (zip.file('ppt/presentation.xml')) await pptx(buf);
    else if (zip.file('xl/workbook.xml') || zip.file('xl/workbook.bin') || /spreadsheet/.test(type)) excel(b, { type: 'array' });
    else if (/presentation/.test(type)) await odf(zip, true);
    else if (/opendocument/.test(type)) await odf(zip, false);
    else if (zip.file('META-INF/container.xml')) await epub(zip);
    else throw new Plain('Nie rozpoznaję tego dokumentu.');
  } else if (b[0] === 0xD0 && b[1] === 0xCF) {
    const cfb = XLSX.CFB.read(b, { type: 'array' }), has = n => XLSX.CFB.find(cfb, n);
    if (has('EncryptedPackage')) throw new Plain('Ten dokument jest zabezpieczony hasłem.');
    if (has('WordDocument')) doc(cfb); else if (has('PowerPoint Document')) ppt(cfb); else excel(b, { type: 'array' });
  } else {
    let text; try { text = new TextDecoder('utf-8', { fatal: true }).decode(b); } catch (e) { text = new TextDecoder('windows-1250').decode(b); }
    if (starts('{\\rtf')) rtf(new TextDecoder('windows-1252').decode(b));
    else if (/^\s*<(!doctype html|html)/i.test(text)) { const p = paper(); p.append(...new DOMParser().parseFromString(text, 'text/html').body.innerText.split('\n').map(x => el('p', '', x))); }
    else excel(text, { type: 'string', raw: true });
  }
  msg.textContent = '';
  if (mode === 'text') applyZoom(false);
}
open().catch(e => { console.error(e && e.stack || e); msg.textContent = e instanceof Plain ? e.message : 'Nie udało się otworzyć tego dokumentu.\nMoże być uszkodzony lub zapisany w nieobsługiwanej wersji.'; page.replaceChildren(); status(''); });
