/* Board Database — a small offline-capable PWA over a CSV file.
 * The CSV schema is documented in AI_INSTRUCTIONS.md; keep FIELDS in sync with it. */
'use strict';

const FIELDS = ['id', 'name', 'manufacturer', 'category', 'mcu', 'voltage', 'description', 'usage',
  'pinout', 'specs', 'interfaces', 'tags', 'photo', 'datasheet', 'notes', 'updated'];

const LABELS = {
  id: 'ID', name: 'Name', manufacturer: 'Manufacturer', category: 'Category', mcu: 'Main chip / MCU',
  voltage: 'Voltage', description: 'Description', usage: 'Usage', pinout: 'Pinout', specs: 'Specs',
  interfaces: 'Interfaces', tags: 'Tags', photo: 'Photo', datasheet: 'Datasheet / docs link',
  notes: 'Notes', updated: 'Updated',
};

const HINTS = {
  id: 'lowercase-with-dashes, unique',
  pinout: 'one pin per line: PIN | Function | Notes',
  specs: 'one per line: Key: Value',
  interfaces: 'separated by ;',
  tags: 'separated by ;',
  photo: 'photos/<id>.jpg, a URL, or take a photo below',
};

const DEFAULT_SOURCE = 'data/boards.csv';
const LS = { db: 'bdb.boards', meta: 'bdb.meta', settings: 'bdb.settings' };

/* ---------------- CSV (RFC 4180) ---------------- */
function parseCSV(text) {
  const rows = [];
  let row = [], field = '', i = 0, inQuotes = false;
  text = text.replace(/^﻿/, '');
  while (i < text.length) {
    const c = text[i];
    if (inQuotes) {
      if (c === '"') {
        if (text[i + 1] === '"') { field += '"'; i += 2; continue; }
        inQuotes = false; i++; continue;
      }
      field += c; i++; continue;
    }
    if (c === '"') { inQuotes = true; i++; continue; }
    if (c === ',') { row.push(field); field = ''; i++; continue; }
    if (c === '\r') { i++; continue; }
    if (c === '\n') { row.push(field); rows.push(row); row = []; field = ''; i++; continue; }
    field += c; i++;
  }
  if (field !== '' || row.length) { row.push(field); rows.push(row); }
  return rows.filter(r => r.some(v => v.trim() !== ''));
}

function csvCell(v) {
  v = v == null ? '' : String(v);
  return /[",\n\r]/.test(v) ? '"' + v.replace(/"/g, '""') + '"' : v;
}

function toCSV(boards) {
  const lines = [FIELDS.join(',')];
  for (const b of boards) lines.push(FIELDS.map(f => csvCell(b[f])).join(','));
  return lines.join('\n') + '\n';
}

/** Turn parsed rows into board objects. Rows may include a header (any column order)
 *  or be bare data rows in FIELDS order. */
function rowsToBoards(rows) {
  if (!rows.length) return [];
  let header = FIELDS, start = 0;
  const first = rows[0].map(h => h.trim().toLowerCase());
  if (first.includes('id') && first.includes('name')) { header = first; start = 1; }
  const out = [];
  for (let r = start; r < rows.length; r++) {
    const b = {};
    header.forEach((h, idx) => { if (FIELDS.includes(h)) b[h] = (rows[r][idx] || '').trim(); });
    if (!b.id && b.name) b.id = slugify(b.name);
    if (b.id) out.push(b);
  }
  return out;
}

function slugify(s) {
  return String(s).toLowerCase().normalize('NFKD').replace(/[^\w\s-]/g, '')
    .trim().replace(/[\s_]+/g, '-').replace(/-+/g, '-').slice(0, 60);
}

/* ---------------- storage ---------------- */
function lsGet(k, def) { try { const v = localStorage.getItem(k); return v ? JSON.parse(v) : def; } catch { return def; } }
function lsSet(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); return true; } catch { return false; } }

const photoStore = (() => {
  let dbp;
  function open() {
    if (!dbp) dbp = new Promise((res, rej) => {
      const r = indexedDB.open('bdb-photos', 1);
      r.onupgradeneeded = () => r.result.createObjectStore('photos');
      r.onsuccess = () => res(r.result);
      r.onerror = () => rej(r.error);
    });
    return dbp;
  }
  async function tx(mode, fn) {
    const db = await open();
    return new Promise((res, rej) => {
      const t = db.transaction('photos', mode);
      const req = fn(t.objectStore('photos'));
      t.oncomplete = () => res(req && req.result);
      t.onerror = () => rej(t.error);
    });
  }
  return {
    get: id => tx('readonly', s => s.get(id)).catch(() => null),
    put: (id, data) => tx('readwrite', s => s.put(data, id)),
    del: id => tx('readwrite', s => s.delete(id)).catch(() => {}),
  };
})();

/* ---------------- state ---------------- */
const state = {
  boards: lsGet(LS.db, null),
  meta: lsGet(LS.meta, { dirty: false, loadedAt: null, source: null }),
  settings: lsGet(LS.settings, { source: DEFAULT_SOURCE }),
  query: '',
  category: '',
};

function save() {
  if (!lsSet(LS.db, state.boards)) toast('Could not save locally (storage full?)');
  lsSet(LS.meta, state.meta);
}

function sourceUrl() { return new URL(state.settings.source || DEFAULT_SOURCE, location.href).href; }

async function loadFromSource({ force = false } = {}) {
  if (!force && state.meta.dirty) return;
  try {
    const res = await fetch(sourceUrl() + (sourceUrl().includes('?') ? '&' : '?') + 't=' + Date.now(), { cache: 'no-store' });
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const boards = rowsToBoards(parseCSV(await res.text()));
    state.boards = boards;
    state.meta = { dirty: false, loadedAt: new Date().toISOString(), source: sourceUrl() };
    save();
    render();
    if (force) toast(`Loaded ${boards.length} boards`);
  } catch (e) {
    if (!state.boards) state.boards = [];
    render();
    toast('Could not load database: ' + e.message + (state.boards.length ? ' (showing saved copy)' : ''));
  }
}

function upsert(list) {
  let added = 0, updated = 0;
  for (const b of list) {
    const i = state.boards.findIndex(x => x.id === b.id);
    if (!b.updated) b.updated = today();
    if (i >= 0) { state.boards[i] = { ...state.boards[i], ...nonEmpty(b) }; updated++; }
    else { state.boards.push(b); added++; }
  }
  state.meta.dirty = true;
  save();
  return { added, updated };
}

function nonEmpty(o) { const r = {}; for (const k in o) if (o[k] !== '' && o[k] != null) r[k] = o[k]; return r; }
function today() { return new Date().toISOString().slice(0, 10); }

/* ---------------- helpers ---------------- */
const $ = s => document.querySelector(s);
const view = $('#view');
function esc(s) { return String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
function splitList(s) { return String(s || '').split(/[;\n]/).map(x => x.trim()).filter(Boolean); }
function linkify(s) { return esc(s).replace(/https?:\/\/[^\s<]+/g, u => `<a href="${u}" target="_blank" rel="noopener">${u}</a>`); }

let toastTimer;
function toast(msg) {
  const t = $('#toast');
  t.textContent = msg; t.hidden = false;
  clearTimeout(toastTimer); toastTimer = setTimeout(() => (t.hidden = true), 3500);
}

async function copyText(text, what = 'Copied') {
  try { await navigator.clipboard.writeText(text); toast(what + ' to clipboard'); }
  catch {
    const ta = document.createElement('textarea'); ta.value = text; document.body.appendChild(ta);
    ta.select(); document.execCommand('copy'); ta.remove(); toast(what + ' to clipboard');
  }
}

async function photoSrc(b) {
  const p = (b.photo || '').trim();
  if (!p) return null;
  if (p.startsWith('local:')) return photoStore.get(p.slice(6));
  if (/^(https?:|data:)/.test(p)) return p;
  try { return new URL(p, sourceUrl()).href; } catch { return null; }
}

function setPhoto(img, b) {
  photoSrc(b).then(src => {
    if (!src) return;
    const el = document.createElement('img');
    el.className = img.className; el.alt = b.name || ''; el.loading = 'lazy';
    el.onload = () => img.replaceWith(el);
    el.src = src;
  });
}

/** Parse pinout text into rows of [pin, function, notes]. Accepts lines with | or tab separators,
 *  or ";"-separated "PIN: function" pairs on one line. */
function parsePinout(text) {
  let lines = String(text || '').split('\n').map(l => l.trim()).filter(Boolean);
  if (lines.length === 1 && lines[0].includes(';') && !lines[0].includes('|')) lines = lines[0].split(';').map(l => l.trim()).filter(Boolean);
  return lines.map(l => {
    if (l.includes('|')) return l.split('|').map(x => x.trim());
    if (l.includes('\t')) return l.split('\t').map(x => x.trim());
    const m = l.match(/^([^:=]+)[:=]\s*(.*)$/);
    return m ? [m[1].trim(), m[2].trim()] : [l];
  });
}

function parseSpecs(text) {
  return String(text || '').split('\n').map(l => l.trim()).filter(Boolean).map(l => {
    const m = l.match(/^([^:]+):\s*(.*)$/);
    return m ? [m[1], m[2]] : ['', l];
  });
}

/* ---------------- views ---------------- */
function setTitle(t, back) {
  $('#title').textContent = t;
  $('#backBtn').hidden = !back;
}

function renderList() {
  setTitle('Boards', false);
  const boards = state.boards || [];
  const cats = [...new Set(boards.map(b => b.category).filter(Boolean))].sort();
  const q = state.query.toLowerCase();
  const shown = boards.filter(b =>
    (!state.category || b.category === state.category) &&
    (!q || FIELDS.some(f => (b[f] || '').toLowerCase().includes(q)))
  ).sort((a, b) => (a.name || a.id).localeCompare(b.name || b.id));

  view.innerHTML = `
    ${state.meta.dirty ? `<div class="banner">You have local changes that are not in the source file yet.
      <button class="btn" data-go="export">Export CSV</button></div>` : ''}
    <div class="search">
      <input id="q" type="search" placeholder="Search name, pin, chip, tag…" value="${esc(state.query)}">
      <select id="cat"><option value="">All categories</option>
        ${cats.map(c => `<option ${c === state.category ? 'selected' : ''}>${esc(c)}</option>`).join('')}
      </select>
    </div>
    <div class="count">${shown.length} of ${boards.length} boards</div>
    <div class="list">
      ${shown.map(b => `
        <button class="item" data-id="${esc(b.id)}">
          <div class="thumb" data-photo="${esc(b.id)}">&#128268;</div>
          <div class="meta"><b>${esc(b.name || b.id)}</b>
            <small>${esc([b.manufacturer, b.mcu].filter(Boolean).join(' · '))}</small>
            <small>${esc(b.category)}</small></div>
        </button>`).join('')}
    </div>
    ${boards.length === 0 ? `<div class="empty">No boards yet.<br>Tap + to add one, or use “Paste AI output”.</div>` : ''}
    <button class="fab" data-go="new" aria-label="Add board">+</button>`;

  view.querySelectorAll('[data-photo]').forEach(el => {
    const b = boards.find(x => x.id === el.dataset.photo); if (b) setPhoto(el, b);
  });
  const qEl = $('#q');
  qEl.oninput = () => {
    state.query = qEl.value;
    const pos = qEl.selectionStart; renderList();
    const n = $('#q'); n.focus(); n.setSelectionRange(pos, pos);
  };
  $('#cat').onchange = e => { state.category = e.target.value; renderList(); };
  view.querySelectorAll('.item').forEach(el => el.onclick = () => go('b/' + encodeURIComponent(el.dataset.id)));
}

function renderDetail(id) {
  const b = (state.boards || []).find(x => x.id === id);
  if (!b) { view.innerHTML = '<div class="empty">Board not found.</div>'; setTitle('Not found', true); return; }
  setTitle(b.name || b.id, true);
  const pins = parsePinout(b.pinout);
  const cols = Math.max(1, ...pins.map(p => p.length));
  const specs = parseSpecs(b.specs);
  const sec = (title, body) => body ? `<div class="section"><h3>${title}</h3>${body}</div>` : '';
  const overview = ['mcu', 'voltage'].filter(f => b[f]).map(f => `<dt>${LABELS[f]}</dt><dd>${esc(b[f])}</dd>`).join('')
    + (b.interfaces ? `<dt>Interfaces</dt><dd>${esc(splitList(b.interfaces).join(', '))}</dd>` : '');

  view.innerHTML = `<div class="detail">
    <div class="photo thumb" id="ph" style="height:200px;font-size:4rem">&#128268;</div>
    <h2>${esc(b.name)}</h2>
    <p class="sub">${esc([b.manufacturer, b.category].filter(Boolean).join(' · '))}</p>
    <div class="chips">${splitList(b.tags).map(t => `<span class="chip">${esc(t)}</span>`).join('')}</div>
    ${sec('Overview', overview && `<dl class="kv">${overview}</dl>`)}
    ${sec('Description', b.description && `<p>${esc(b.description)}</p>`)}
    ${sec('Usage', b.usage && `<p>${esc(b.usage)}</p>`)}
    ${sec('Pinout', pins.length && `<div class="table-wrap"><table>
      <thead><tr><th>Pin</th>${cols > 1 ? '<th>Function</th>' : ''}${cols > 2 ? '<th>Notes</th>' : ''}</tr></thead>
      <tbody>${pins.map(p => `<tr>${Array.from({ length: cols }, (_, i) => `<td>${esc(p[i] || '')}</td>`).join('')}</tr>`).join('')}</tbody>
    </table></div>`)}
    ${sec('Specs', specs.length && `<dl class="kv">${specs.map(([k, v]) => `<dt>${esc(k)}</dt><dd>${esc(v)}</dd>`).join('')}</dl>`)}
    ${sec('Datasheet', b.datasheet && `<p>${linkify(b.datasheet)}</p>`)}
    ${sec('Notes', b.notes && `<p>${linkify(b.notes)}</p>`)}
    <p class="sub">ID: ${esc(b.id)}${b.updated ? ' · updated ' + esc(b.updated) : ''}</p>
    <div class="actions">
      <button class="btn primary" data-go="edit/${encodeURIComponent(b.id)}">Edit</button>
      <button class="btn" id="copyRow">Copy CSV row</button>
      <button class="btn" id="askAi">Copy AI update prompt</button>
      ${(b.photo || '').startsWith('local:') ? '<button class="btn" id="savePhoto">Save photo file</button>' : ''}
      <button class="btn danger" id="del">Delete</button>
    </div></div>`;

  setPhoto($('#ph'), b);
  $('#copyRow').onclick = () => copyText(toCSV([b]).split('\n').slice(1).join('\n').trim(), 'CSV row copied');
  $('#askAi').onclick = () => copyText(updatePrompt(b), 'Prompt copied');
  const sp = $('#savePhoto');
  if (sp) sp.onclick = async () => {
    const data = await photoStore.get(b.id);
    if (data) downloadDataUrl(data, b.id + '.jpg');
  };
  $('#del').onclick = () => {
    if (!confirm(`Delete “${b.name || b.id}”?`)) return;
    state.boards = state.boards.filter(x => x.id !== b.id);
    state.meta.dirty = true; save(); photoStore.del(b.id);
    go('');
  };
}

function renderEdit(id) {
  const existing = id ? (state.boards || []).find(x => x.id === id) : null;
  const b = existing ? { ...existing } : {};
  setTitle(existing ? 'Edit ' + (b.name || b.id) : 'New board', true);
  const big = ['description', 'usage', 'notes'];
  const mono = ['pinout', 'specs'];
  view.innerHTML = `<form id="f">
    ${FIELDS.filter(f => f !== 'updated').map(f => `
      <label for="f_${f}">${LABELS[f]} ${HINTS[f] ? `<span class="hint">— ${HINTS[f]}</span>` : ''}</label>
      ${big.includes(f) || mono.includes(f)
        ? `<textarea id="f_${f}" name="${f}" class="${mono.includes(f) ? 'mono' : ''}">${esc(b[f])}</textarea>`
        : `<input type="text" id="f_${f}" name="${f}" value="${esc(b[f])}" ${f === 'name' ? 'required' : ''} autocomplete="off">`}
      ${f === 'photo' ? `<div class="actions"><label class="btn" style="margin:0">&#128247; Take / choose photo
        <input type="file" id="photoFile" accept="image/*" capture="environment" hidden></label>
        <span class="hint" id="photoState"></span></div>` : ''}
    `).join('')}
    <div class="actions">
      <button class="btn primary" type="submit">Save</button>
      <button class="btn" type="button" data-go="${existing ? 'b/' + encodeURIComponent(existing.id) : ''}">Cancel</button>
    </div></form>`;

  let pendingPhoto = null;
  $('#photoFile').onchange = async e => {
    const file = e.target.files[0]; if (!file) return;
    try { pendingPhoto = await resizeImage(file, 1280, 0.82); $('#photoState').textContent = 'Photo ready ✓'; }
    catch { toast('Could not read image'); }
  };
  $('#f_name').oninput = e => { if (!existing && !$('#f_id').dataset.touched) $('#f_id').value = slugify(e.target.value); };
  $('#f_id').oninput = e => { e.target.dataset.touched = '1'; };

  $('#f').onsubmit = async e => {
    e.preventDefault();
    const fd = new FormData(e.target);
    const nb = {};
    FIELDS.forEach(f => { if (f !== 'updated') nb[f] = String(fd.get(f) || '').trim(); });
    nb.id = slugify(nb.id || nb.name);
    if (!nb.id) { toast('Name is required'); return; }
    if (state.boards.some(x => x.id === nb.id && x !== existing)) { toast('ID already exists: ' + nb.id); return; }
    if (pendingPhoto) { await photoStore.put(nb.id, pendingPhoto); nb.photo = 'local:' + nb.id; }
    else if (existing && existing.id !== nb.id && (nb.photo || '').startsWith('local:')) {
      const data = await photoStore.get(existing.id);
      if (data) { await photoStore.put(nb.id, data); await photoStore.del(existing.id); nb.photo = 'local:' + nb.id; }
    }
    nb.updated = today();
    if (existing) state.boards[state.boards.indexOf(existing)] = nb; else state.boards.push(nb);
    state.meta.dirty = true; save();
    go('b/' + encodeURIComponent(nb.id));
  };
}

function renderPaste() {
  setTitle('Paste AI output', true);
  view.innerHTML = `
    <p>Ask Gemini or Claude for a board entry using the <a href="#/prompt">AI prompt</a>, then paste the CSV it returns here.
       A header row is optional. Existing boards with the same <code>id</code> are updated; others are added.</p>
    <textarea id="paste" class="mono" placeholder="id,name,manufacturer,…&#10;my-board,My Board,…"></textarea>
    <div class="actions">
      <button class="btn primary" id="doPaste">Add to database</button>
      <button class="btn" id="fromClip">Paste from clipboard</button>
    </div>`;
  $('#fromClip').onclick = async () => {
    try { $('#paste').value = await navigator.clipboard.readText(); } catch { toast('Clipboard not available — long-press the box and paste'); }
  };
  $('#doPaste').onclick = () => {
    let txt = $('#paste').value.replace(/```[a-z]*\n?/gi, '').trim();
    const boards = rowsToBoards(parseCSV(txt));
    if (!boards.length) { toast('No rows found — check the CSV'); return; }
    const { added, updated } = upsert(boards);
    toast(`${added} added, ${updated} updated`);
    go(boards.length === 1 ? 'b/' + encodeURIComponent(boards[0].id) : '');
  };
}

const AI_PROMPT = () => `You are filling an electronics board database. Look at the attached photo(s) of an electronic board/module and identify it (read the silkscreen, chip markings, connectors).

Return ONLY a CSV block (no commentary) with this exact header and ONE data row:
${FIELDS.join(',')}

Field rules:
- id: lowercase-with-dashes, e.g. esp32-devkitc-v4
- name, manufacturer, category (e.g. "Microcontroller board", "Sensor module", "Power module", "Motor driver", "Display", "Communication module")
- mcu: main chip(s) on the board
- voltage: logic level and supply range
- description: 1-3 sentences on what it is
- usage: typical applications and how it is used
- pinout: ONE PIN PER LINE, formatted "PIN | Function | Notes" (header pins in physical order)
- specs: one per line "Key: Value" (clock, memory, current limits, size...)
- interfaces: separated by ";" (e.g. UART; I2C; SPI)
- tags: separated by ";"
- photo: photos/<id>.jpg
- datasheet: official documentation URL if you know it, otherwise empty
- notes: uncertainties, warnings, identification confidence
- updated: ${today()}

Wrap any field containing commas, quotes or line breaks in double quotes, and double any quote inside it ("").
If you cannot read something, leave it empty and say so in notes. Do not invent pins.`;

function updatePrompt(b) {
  return `${AI_PROMPT()}

This board already exists in the database. Improve and complete this existing row (keep the same id, fix mistakes, fill empty fields):
${toCSV([b]).trim()}`;
}

function renderPrompt() {
  setTitle('AI prompt', true);
  view.innerHTML = `
    <p>Copy this prompt, open Gemini (or Claude), attach a photo of the board and paste the prompt.
       Then copy the CSV answer and use <a href="#/paste">Paste AI output</a>.</p>
    <textarea class="mono" readonly style="min-height:340px">${esc(AI_PROMPT())}</textarea>
    <div class="actions">
      <button class="btn primary" id="cp">Copy prompt</button>
      <a class="btn" href="https://gemini.google.com/app" target="_blank" rel="noopener">Open Gemini</a>
      <a class="btn" href="https://claude.ai/new" target="_blank" rel="noopener">Open Claude</a>
    </div>`;
  $('#cp').onclick = () => copyText(AI_PROMPT(), 'Prompt copied');
}

function renderExport() {
  setTitle('Export CSV', true);
  const hasLocal = state.boards.some(b => (b.photo || '').startsWith('local:'));
  view.innerHTML = `
    <p>Your database has <b>${state.boards.length}</b> boards. Share or download <code>boards.csv</code> and replace
       <code>docs/data/boards.csv</code> in the repository (or ask an AI agent to commit it).</p>
    ${hasLocal ? `<p class="banner">Some boards have photos taken on this phone. In the exported file they point to
       <code>photos/&lt;id&gt;.jpg</code> — use “Save photo file” on each board and upload them to <code>docs/data/photos/</code>.</p>` : ''}
    <div class="actions">
      <button class="btn primary" id="share">Share…</button>
      <button class="btn" id="dl">Download</button>
      <button class="btn" id="cp">Copy to clipboard</button>
      <button class="btn" id="clean">Mark as saved</button>
    </div>`;
  const csv = () => toCSV(state.boards.map(b => (b.photo || '').startsWith('local:') ? { ...b, photo: `photos/${b.id}.jpg` } : b));
  const file = () => new File([csv()], 'boards.csv', { type: 'text/csv' });
  $('#share').onclick = async () => {
    const f = file();
    if (navigator.canShare && navigator.canShare({ files: [f] })) {
      try { await navigator.share({ files: [f], title: 'boards.csv' }); } catch (e) { if (e.name !== 'AbortError') toast('Share failed'); }
    } else { download(f); }
  };
  $('#dl').onclick = () => download(file());
  $('#cp').onclick = () => copyText(csv(), 'CSV copied');
  $('#clean').onclick = () => { state.meta.dirty = false; save(); toast('Marked as saved'); };
}

function renderSettings() {
  setTitle('Settings', true);
  view.innerHTML = `<form id="sf">
    <label for="src">Database CSV URL <span class="hint">— relative path or full URL (e.g. a raw GitHub link)</span></label>
    <input type="url" id="src" value="${esc(state.settings.source)}" placeholder="${DEFAULT_SOURCE}" inputmode="url">
    <div class="actions">
      <button class="btn primary">Save &amp; reload</button>
      <button class="btn" type="button" id="reset">Use default</button>
    </div>
    <p class="sub">Loaded from: ${esc(state.meta.source || '—')}<br>At: ${esc(state.meta.loadedAt || '—')}</p>
  </form>`;
  $('#src').type = 'text';
  $('#reset').onclick = () => { $('#src').value = DEFAULT_SOURCE; };
  $('#sf').onsubmit = e => {
    e.preventDefault();
    state.settings.source = $('#src').value.trim() || DEFAULT_SOURCE;
    lsSet(LS.settings, state.settings);
    if (state.meta.dirty && !confirm('Discard local changes and load from the new source?')) return;
    loadFromSource({ force: true }).then(() => go(''));
  };
}

/* ---------------- files ---------------- */
function download(file) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(file); a.download = file.name;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
}
function downloadDataUrl(dataUrl, name) {
  const a = document.createElement('a'); a.href = dataUrl; a.download = name;
  document.body.appendChild(a); a.click(); a.remove();
}

function resizeImage(file, max, quality) {
  return new Promise((res, rej) => {
    const img = new Image();
    img.onload = () => {
      const s = Math.min(1, max / Math.max(img.width, img.height));
      const c = document.createElement('canvas');
      c.width = Math.round(img.width * s); c.height = Math.round(img.height * s);
      c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
      URL.revokeObjectURL(img.src);
      res(c.toDataURL('image/jpeg', quality));
    };
    img.onerror = rej;
    img.src = URL.createObjectURL(file);
  });
}

$('#fileInput').onchange = async e => {
  const f = e.target.files[0]; if (!f) return;
  const boards = rowsToBoards(parseCSV(await f.text()));
  e.target.value = '';
  if (!boards.length) { toast('No boards found in file'); return; }
  const replace = confirm(`Found ${boards.length} boards.\nOK = replace the whole database\nCancel = merge into current`);
  if (replace) { state.boards = boards; state.meta.dirty = true; save(); toast('Database replaced'); }
  else { const r = upsert(boards); toast(`${r.added} added, ${r.updated} updated`); }
  go('');
};

/* ---------------- routing & menu ---------------- */
function go(path) { location.hash = '#/' + path; }

function render() {
  if (!state.boards) { view.innerHTML = '<div class="empty">Loading…</div>'; return; }
  const h = decodeURIComponent(location.hash.replace(/^#\/?/, ''));
  const [route, ...rest] = h.split('/');
  const arg = rest.join('/');
  window.scrollTo(0, 0);
  switch (route) {
    case 'b': return renderDetail(arg);
    case 'edit': return renderEdit(arg);
    case 'new': return renderEdit(null);
    case 'paste': return renderPaste();
    case 'prompt': return renderPrompt();
    case 'export': return renderExport();
    case 'settings': return renderSettings();
    default: return renderList();
  }
}

window.addEventListener('hashchange', render);
$('#backBtn').onclick = () => (history.length > 1 ? history.back() : go(''));
$('#menuBtn').onclick = e => { e.stopPropagation(); $('#menu').hidden = !$('#menu').hidden; };
document.addEventListener('click', e => {
  if (!e.target.closest('#menu')) $('#menu').hidden = true;
  const g = e.target.closest('[data-go]');
  if (g) { e.preventDefault(); go(g.dataset.go); }
});
$('#menu').addEventListener('click', e => {
  const a = e.target.closest('[data-action]'); if (!a) return;
  $('#menu').hidden = true;
  const act = a.dataset.action;
  if (act === 'add') go('new');
  else if (act === 'import') $('#fileInput').click();
  else if (act === 'reload') {
    if (state.meta.dirty && !confirm('You have local changes. Discard them and reload from the source file?')) return;
    loadFromSource({ force: true });
  } else go(act);
});

if ('serviceWorker' in navigator) navigator.serviceWorker.register('sw.js').catch(() => {});

render();
loadFromSource();
