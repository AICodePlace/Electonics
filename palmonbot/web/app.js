'use strict';
const $ = id => document.getElementById(id);
const all = q => [...document.querySelectorAll(q)];
const el = (tag, props = {}, ...kids) => { const e = Object.assign(document.createElement(tag), props); e.append(...kids); return e; };
const wait = ms => new Promise(r => setTimeout(r, ms));
const store = {
  get(k, d) { try { return JSON.parse(localStorage.getItem('palmon.' + k)) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem('palmon.' + k, JSON.stringify(v)); } catch { /* private window */ } },
};
let state = null, ai = null, lib = null, homeData = null;   // last answers from the server
let shot = null, box = null, move = null, running = false, page = 'home', mode = 'watch';

// ---- talking to the server
let msgTimer;
function say(text, bad) {
  clearTimeout(msgTimer);
  (bad && document.querySelector('dialog[open]') || document.body).append($('msg'));   // an open dialog covers the page
  $('msg').firstElementChild.textContent = text; $('msg').className = bad ? 'bad' : ''; $('msg').hidden = !text;
  if (text && !bad) msgTimer = setTimeout(() => $('msg').hidden = true, 5000);
}
$('msg').lastElementChild.onclick = () => say('');
async function post(name, body = {}) {
  let r;
  const raw = body instanceof Blob;
  try {
    r = await fetch('/api/' + name, { method: 'POST', headers: { 'Content-Type': raw ? 'application/zip' : 'application/json', 'X-Palmon-Bot': '1' }, body: raw ? body : JSON.stringify(body) });
  } catch { throw Error('The bot program is not running. Start it again and reload this page.'); }
  if (!r.ok) throw Error((await r.json()).error);
  return r;
}
const api = async (n, b) => (await post(n, b)).json();
// Runs a button's work and shows its message or error.
async function act(fn, after) {
  try { const r = await fn(); if (r?.message) say(r.message); else if ($('msg').className) say(''); if (after) await after(); return true; }
  catch (e) { say(e.message, true); return false; }
}
const on = (id, fn, after) => $(id).onclick = async () => { $(id).disabled = true; await act(fn, after); $(id).disabled = false; buttons(); };
function ask(title, text, ok, value) {
  $('askt').textContent = title; $('askp').textContent = text; $('askok').textContent = ok;
  $('askv').hidden = value === undefined; $('askv').value = value ?? '';
  const d = $('ask'); d.returnValue = 'no'; d.showModal();
  return new Promise(res => d.onclose = () => res(d.returnValue === 'ok' ? (value === undefined ? true : $('askv').value.trim()) : null));
}
const small = (text, label, onclick) => el('button', { className: 'small', textContent: text, ariaLabel: label || text, onclick });
const fill = (id, items, none) => $(id).replaceChildren(...items.length ? items : [el('li', { className: 'hint' }, none)]);
const num = v => Number(v).toLocaleString();
const when = t => new Date(t * 1000).toLocaleString([], { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });

// ---- pages
const PAGES = {
  home: ['Home', 'M4 11l8-7 8 7v9H4zM10 20v-6h4v6'], ai: ['AI player', 'M12 3l2.4 6.6L21 12l-6.6 2.4L12 21l-2.4-6.6L3 12l6.6-2.4z'],
  rules: ['Rules', 'M9 6h11M9 12h11M9 18h11M4 6h.01M4 12h.01M4 18h.01'], teach: ['Teach', 'M4 20l4-1L19 8l-3-3L5 16zM14 7l3 3'],
  knowledge: ['Knowledge', 'M12 6c-3-2-6-2-8-1v13c2-1 5-1 8 1 3-2 6-2 8-1V5c-2-1-5-1-8 1zM12 6v13'], schedule: ['Schedule', 'M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16zM12 8v4l3 2'],
  history: ['History', 'M5 20V11M12 20V4M19 20v-6'], settings: ['Settings', 'M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4'],
};
for (const [id, [name, d]] of Object.entries(PAGES)) {
  const b = el('button', { onclick: () => go(id) }); b.dataset.page = id;
  b.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${d}"/></svg>`; b.append(name);
  document.querySelector('nav').append(b);
}
const OPEN = { home: loadHome, history: loadHistory, schedule: loadSchedule, settings: devices };
function go(id) {
  page = id; if (location.hash !== '#' + id) history[location.hash ? 'pushState' : 'replaceState'](null, '', '#' + id);
  for (const p of Object.keys(PAGES)) $(p).hidden = p !== id;
  for (const b of all('nav button')) b.dataset.page === id ? b.setAttribute('aria-current', 'page') : b.removeAttribute('aria-current');
  document.body.classList.toggle('teaching', id === 'teach');
  setMode(id === 'teach' ? 'box' : mode === 'box' ? 'watch' : mode);
  scrollTo(0, 0);
  if (OPEN[id] && state) act(OPEN[id]);
}
for (const b of all('[data-go]')) b.onclick = () => go(b.dataset.go);

// ---- game screen
const MODES = {
  watch: 'Shows the game. Turn on Live to follow it.', touch: 'Click to tap, drag to swipe, press longer to hold. This plays the game for real.',
  box: 'Drag to draw a box round a button or number.',
};
function setMode(m) {
  mode = m; if (m !== 'box') clearBox();
  $('screen').className = m; $('modehint').textContent = MODES[m];
  for (const b of all('[data-mode]')) b.setAttribute('aria-pressed', b.dataset.mode === m);
}
for (const b of all('[data-mode]')) b.onclick = () => setMode(b.dataset.mode);
async function show(id) {
  const r = await post('shot', id ? { shot: id } : {}), url = URL.createObjectURL(await r.blob());
  if ((box || from) && !id) return URL.revokeObjectURL(url);   // a box was started meanwhile: keep its picture
  shot = +r.headers.get('X-Shot');
  const old = $('shot').src; $('shot').src = url; if (old) URL.revokeObjectURL(old);
  $('shot').hidden = false; $('empty').hidden = true; $('hits').replaceChildren();
  await $('shot').decode().catch(() => {});
}
function buttons() {
  const has = !!box;
  $('clear').hidden = !has; $('savebox').disabled = !has; $('lstep').disabled = !has || running;
  $('boxstate').textContent = has ? 'Box drawn. Now say what it is.' : 'First draw a box round it on the game screen.';
  for (const id of ['dry', 'real', 'airun', 'next', 'back', 'gopen']) $(id).disabled = running;
  $('domove').hidden = !move || running; $('stop').hidden = !running; $('dismiss').hidden = running;
}
function clearBox() { box = null; $('box').hidden = true; buttons(); }
function place(e, [x, y, w, h]) {
  const i = $('shot');
  Object.assign(e.style, { left: x / i.naturalWidth * 100 + '%', top: y / i.naturalHeight * 100 + '%', width: w / i.naturalWidth * 100 + '%', height: h / i.naturalHeight * 100 + '%' });
}
const spot = (p, text) => { const i = $('shot'), h = el('div', { className: 'hit' }, el('b', {}, text)), s = i.naturalWidth * .09; place(h, [p[0] - s / 2, p[1] - s / 2, s, s]); return h; };
let from = null, began = 0;
const at = e => {
  const r = $('shot').getBoundingClientRect(), i = $('shot'), c = (v, m) => Math.round(Math.min(1, Math.max(0, v)) * m);
  return [c((e.clientX - r.left) / r.width, i.naturalWidth), c((e.clientY - r.top) / r.height, i.naturalHeight)];
};
$('screen').onpointerdown = e => {
  if ($('shot').hidden || mode === 'watch') return;
  from = at(e); began = Date.now(); $('screen').setPointerCapture(e.pointerId); $('hits').replaceChildren();
  if (mode === 'box') box = [...from, 0, 0];
};
$('screen').onpointermove = e => {
  if (!from || mode !== 'box') return;
  const [x, y] = at(e); box = [Math.min(x, from[0]), Math.min(y, from[1]), Math.abs(x - from[0]), Math.abs(y - from[1])];
  place($('box'), box); $('box').hidden = false;
};
$('screen').onpointerup = async e => {
  if (!from) return;
  const a = from, b = at(e), ms = Date.now() - began; from = null;
  if (mode === 'box') { if (box[2] < 8 || box[3] < 8) clearBox(); return buttons(); }
  const last = [$('shot').naturalWidth - 1, $('shot').naturalHeight - 1], p = [...a, ...b].map((v, i) => Math.min(v, last[i % 2]));
  $('hits').replaceChildren(spot(p, 'tap'));
  act(async () => { await api('touch', { shot, x: p[0], y: p[1], x2: p[2], y2: p[3], ms }); await wait(700); await show(); });
};
$('screen').onpointercancel = () => { from = null; clearBox(); };
async function afterTap() { clearBox(); await wait(1500); await show(); }
on('refresh', async () => { clearBox(); await show(); });
on('clear', async () => clearBox());
on('back', async () => { await api('touch', { key: 'back' }); await wait(700); await show(); });
(async () => { for (;;) { await wait(1500); if ($('live').checked && !box && !from && !move && !document.hidden && state?.serial) try { await show(); } catch (e) { $('live').checked = false; say(e.message, true); } } })();

// ---- home
async function loadHome() {
  homeData = await api('home');
  drawHome();
}
const has = k => state.pictures.some(p => p.kind === k);
function drawHome() {
  if (!homeData || !state) return;
  const h = homeData, device = !!state.serial, rules = !!state.rules.split('\n').some(l => l.split('#')[0].trim());
  const night = new Date().getHours() < 6 || new Date().getHours() >= 20;
  document.body.classList.toggle('night', night); $('day').toggleAttribute('hidden', night); $('nightsky').toggleAttribute('hidden', !night);
  document.body.classList.toggle('playing', running); document.body.classList.toggle('asleep', !device && !running);
  const names = lib.scenarios.filter(s => ticked().includes(s.id)).map(s => s.name), b = [];
  const go1 = (t, f, cls = '') => el('button', { textContent: t, className: cls, onclick: f });
  if (running) { $('htitle').textContent = 'Playing now'; $('htext').textContent = 'Follow it in the bar below. Stop it whenever you like.'; b.push(go1('Stop', () => $('stop').click(), 'go')); }
  else if (!device) { $('htitle').textContent = 'Let’s find your game'; $('htext').textContent = 'Start your emulator or plug in your phone, then connect it.'; b.push(go1('Connect a device', () => go('settings'), 'go')); }
  else if (h.ai_ready) { $('htitle').textContent = 'Ready to play'; $('htext').textContent = names.length ? 'The AI will do: ' + names.join(', ') + '.' : 'Choose what the AI should do.'; b.push(names.length ? go1('Start play', () => $('airun').click(), 'go') : go1('Choose scenarios', () => go('ai'), 'go')); if (names.length) b.push(go1('Change', () => go('ai'))); if (rules) b.push(go1('Play by rules', () => $('real').click())); }
  else if (rules) { $('htitle').textContent = 'Ready to play'; $('htext').textContent = 'Your rules are set. Connect an AI if you want it to make decisions.'; b.push(go1('Play by rules', () => $('real').click(), 'go'), go1('Connect an AI', () => go('settings'))); }
  else { $('htitle').textContent = 'Almost there'; $('htext').textContent = 'Connect an AI to play for you, or write your own rules.'; b.push(go1('Connect an AI', () => go('settings'), 'go'), go1('Write rules', () => go('rules'))); }
  $('hbtns').replaceChildren(...b);
  const steps = [[device, 'Connect your game device', 'settings'], [!!h.settings.game, 'Remember which app is the game', 'settings'], [has('home'), 'Show it the main screen', 'teach', 'home'],
    [has('stop'), 'Show it the purchase screens', 'teach', 'stop'], [has('tap'), 'Show it the close button', 'teach', 'tap'], [h.ai_ready, 'Connect an AI', 'settings']];
  $('setup').hidden = steps.every(s => s[0]);
  $('steps').replaceChildren(...steps.map(([ok, text, to, k]) => {
    const t = el('span', { className: 'tick', ariaLabel: ok ? 'Done' : 'To do', role: 'img' }); if (ok) t.innerHTML = '<svg viewBox="0 0 24 24"><path d="M4 13l5 5L20 6"/></svg>';
    return el('li', { className: ok ? 'ok' : '' }, t, el('span', {}, text), ...ok ? [] : [small('Do it', 'Do it: ' + text, () => { go(to); if (k) { $('kind').value = k; $('order').value = 90; if (k === 'tap') $('name').value = 'close'; kind(); } })]);
  }));
  $('tmoves').textContent = num(h.today.moves); $('tof').textContent = `of ${num(h.settings.daily_moves)} moves`;
  $('tbar').style.width = Math.min(100, h.today.moves / h.settings.daily_moves * 100) + '%';
  $('tcost').textContent = money(h.today, h.settings) || (h.today.moves ? 'Enter prices in Settings to see the cost.' : 'Nothing spent yet today.');
  $('tnext').textContent = h.next ? `${when(h.next.at)}: ${h.next.name}` : 'Nothing planned.';
  $('nums').replaceChildren(...Object.entries(h.series).map(([name, p]) => {
    const c = el('div', { className: 'card num' }, el('h3', {}, name.replace(/_/g, ' ')));
    if (!p.length) { c.append(el('p', { className: 'hint' }, 'Shown after the first run.')); return c; }
    const v = p.map(x => x[1]), d = v.at(-1) - v[0];
    c.append(el('b', {}, short(v.at(-1))), el('p', { className: 'hint' }, p.length < 2 ? 'First reading.' : `${d < 0 ? 'Down' : 'Up'} ${short(Math.abs(d))} since ${when(p[0][0])}`));
    if (p.length > 1) {
      const lo = Math.min(...v), hi = Math.max(...v), t0 = p[0][0], t1 = p.at(-1)[0], xy = p.map(([t, y]) => `${((t - t0) / (t1 - t0 || 1) * 100).toFixed(1)},${(42 - (y - lo) / (hi - lo || 1) * 38).toFixed(1)}`).join(' ');
      const g = el('div'); g.innerHTML = `<svg viewBox="0 0 100 46" preserveAspectRatio="none" aria-hidden="true"><polygon points="0,46 ${xy} 100,46" fill="var(--sun)" opacity=".3"/><polyline points="${xy}" fill="none" stroke="var(--sun)" stroke-width="3" vector-effect="non-scaling-stroke" stroke-linejoin="round"/></svg>`; c.append(g);
    }
    return c;
  }));
  fill('hruns', h.runs.map(runRow), 'No runs yet. The first one will show here.');
}
const short = v => new Intl.NumberFormat([], { notation: 'compact', maximumFractionDigits: 2 }).format(v);
const money = (u, s) => s.price_in || s.price_out ? `About ${u.cost.toFixed(2)} in your price list's currency, at most.` : '';
const runRow = r => el('li', {}, el('span', {}, r.title + (r.by === 'schedule' ? ' (schedule)' : '')), el('small', {}, when(r.began)), el('small', {}, `${r.moves} ${r.moves === 1 ? 'move' : 'moves'}, ${Math.max(1, Math.round((r.ended - r.began) / 60))} min${r.cost ? ', about ' + r.cost.toFixed(2) : ''}`),
  ...r.attention ? [el('b', { style: 'color:var(--bad)' }, 'Needed you')] : [], small('Log', 'Log of ' + when(r.began), () => act(async () => { $('oldlog').textContent = (await api('run_log', { id: r.id })).lines.join('\n'); $('logbox').showModal(); })));

// ---- AI player
const ticked = () => store.get('ticked', ['collect']);
async function loadLib() { lib = await api('ai_library'); drawScen(); drawNotes(); drawWhat(); }
function drawScen() {
  const t = ticked();
  $('scen').replaceChildren(...lib.scenarios.map(x => {
    const c = el('input', { type: 'checkbox', value: x.id, id: 'sc-' + x.id, checked: t.includes(x.id), onchange: () => { store.set('ticked', all('#scen input:checked').map(i => i.value)); dropMove(); drawWhat(); } });
    return el('div', {}, el('label', { htmlFor: c.id }, c, el('b', {}, x.name), el('small', {}, x.goal)), el('div', { className: 'row' }, el('small', { className: 'push' }, `Up to ${x.moves} moves`), small('Edit', 'Edit ' + x.name, () => editScen(x)),
      ...x.mine ? [small('Remove', 'Remove ' + x.name, async () => { if (await ask('Remove your version?', 'A scenario that came with the bot goes back to its original text.', 'Remove')) act(() => api('ai_scenario', { id: x.id, delete: true }), loadLib); })] : []));
  }));
}
// One dialog edits both scenarios and notes.
function editor(title, nameLabel, textLabel, name, text, moves, save) {
  $('et').textContent = title; $('enl').textContent = nameLabel; $('etl').textContent = textLabel; $('en').value = name; $('ex').value = text; $('eml').hidden = moves === null; $('em').value = moves ?? 1;
  $('esave').onclick = async () => { if (await act(save, loadLib)) { $('edit').close(); dropMove(); } };
  $('edit').showModal();
}
const editScen = x => editor(x.id ? 'Change scenario' : 'New scenario', 'Name', 'Goal: what to do, what to avoid, when to stop', x.name, x.goal, x.moves, () => api('ai_scenario', { id: x.id, name: $('en').value, goal: $('ex').value, moves: +$('em').value }));
$('newscen').onclick = () => editScen({ id: '', name: '', goal: '', moves: 30 });
const everyShown = () => { $('everyl').hidden = +$('airounds').value < 2; }; $('airounds').oninput = everyShown; everyShown();
const ADVICE = $('advice').textContent;
function dropMove() { move = null; $('advice').textContent = ADVICE; $('hits').replaceChildren(); buttons(); }
on('next', async () => {
  const id = lib.scenarios.map(s => s.id).find(i => ticked().includes(i)); if (!id) throw Error('Tick a scenario first.');
  dropMove(); $('advice').textContent = 'The AI is looking at the screen…';
  let r; try { r = await api('ai_next', { scenario: id }); } catch (e) { dropMove(); throw e; }
  clearBox(); await show(r.shot); move = r.move;
  $('advice').replaceChildren(el('b', {}, 'Sees: '), move.see, el('br'), el('b', {}, 'Why: '), move.why, el('br'), el('b', {}, 'Move: '), move.text);
  const i = $('shot'), px = p => [p[0] * i.naturalWidth, p[1] * i.naturalHeight];
  $('hits').replaceChildren(...move.from ? [spot(px(move.from), move.move)] : [], ...move.to ? [spot(px(move.to), 'to here')] : []);
});
on('domove', async () => { dropMove(); const r = await api('ai_do'); await show(); return r; });
on('airun', async () => {
  const ids = lib.scenarios.map(s => s.id).filter(i => ticked().includes(i)); if (!ids.length) throw Error('Tick at least one scenario.');
  if (!await ask('Start play?', `The AI will really tap the game: ${ids.length} scenario${ids.length > 1 ? 's' : ''}, up to ${$('aimoves').value} moves in all. It refuses spending that it can recognise, but this is not a guarantee. Watch the first runs.`, 'Start play')) return;
  dropMove(); clearBox();
  await api('ai_play', { scenarios: ids, moves: +$('aimoves').value, minutes: +$('aiminutes').value, rounds: +$('airounds').value, every: +$('aievery').value }); await started();
});
async function started() { setMode('watch'); $('live').checked = true; await job(); }

// ---- knowledge
function drawNotes() {
  $('notes').replaceChildren(...lib.notes.map(n => el('details', {}, el('summary', {}, n.title + (n.mine ? ' (yours)' : '')), el('p', { className: 'pre' }, n.text),
    el('p', { className: 'hint' }, n.checked ? `Checked ${n.checked}. ` : '', ...n.sources.filter(u => /^https?:\/\//.test(u)).flatMap((u, i) => [el('a', { href: u, target: '_blank', rel: 'noreferrer', textContent: 'Source ' + (i + 1) }), ' '])),
    ...n.mine ? [el('div', { className: 'row' }, small('Edit', 'Edit ' + n.title, () => editNote(n)), small('Delete', 'Delete ' + n.title, async () => { if (await ask('Delete this note?', 'The AI will no longer read it.', 'Delete')) act(() => api('ai_note', { file: n.file, delete: true }), loadLib); }))] : [])));
  $('lcount').textContent = `Learned while playing (${lib.learned.length})`; $('lforget').hidden = !lib.learned.length;
  fill('learned', lib.learned.map(t => el('li', {}, el('span', {}, t))), 'Nothing yet. The scenario "Look around and learn the screens" fills this.');
}
const editNote = n => editor(n.file ? 'Change note' : n.text ? 'Check these notes' : 'New note', 'Title', 'What the AI should know', n.title, n.text, null, () => api('ai_note', { file: n.file, title: $('en').value, text: $('ex').value, source: n.sources[0] || '' }));
$('newnote').onclick = () => editNote({ file: '', title: '', text: '', sources: [] });
on('nfetch', async () => { say('The AI is reading the page. This can take a minute.'); const n = await api('ai_fetch', { url: $('nurl').value }); say(''); $('nurl').value = ''; editNote({ file: '', title: n.title, text: n.text, sources: [n.source] }); });
on('lforget', async () => { if (await ask('Forget all?', 'The AI has to find these things out again.', 'Forget')) return api('ai_forget'); }, loadLib);

// ---- teach
const KINDS = {
  tap: ['Pressed every time it shows. Lower order goes first: use 90 for a close or back button.', 'help'],
  stop: ['The bot stops and hands over when it sees this. Save one for every purchase screen.', 'buy'],
  home: ['Box something that shows only on the main screen. Rules run only while it is visible.', ''],
  see: ['Never tapped. Use it in a rule, such as "hut_idle is showing".', 'hut_idle'],
  number: ['Box only the number, without its icon, on the main screen. It is also charted on the home page.', 'gold'],
};
function kind() { const k = $('kind').value; $('kindhint').textContent = KINDS[k][0]; $('name').placeholder = KINDS[k][1]; $('orderl').hidden = k !== 'tap'; $('namel').hidden = k === 'home'; }
$('kind').onchange = kind; kind();
const tidy = s => s.trim().replace(/\s+/g, '_');
on('savebox', async () => {
  const k = $('kind').value, n = tidy($('name').value);
  if (k !== 'home' && !n) throw Error('Give it a name first.');
  if (k === 'see' && (/^\d/.test(n) || /^stop/.test(n) || n === 'home')) throw Error('Choose a name that does not start with a number or "stop", and is not "home".');
  const name = k === 'home' ? 'home' : k === 'stop' ? 'stop_' + n : k === 'tap' ? String(+$('order').value || 0).padStart(2, '0') + '_' + n : n;
  if ((k === 'number' ? state.readings.includes(name) : state.pictures.some(p => p.name === name)) && !await ask('Replace ' + name + '?', 'You have already saved one with this name.', 'Replace')) return;
  const r = await api(k === 'number' ? 'reading' : 'picture', { shot, box, name }); $('name').value = ''; clearBox(); return r;
}, load);
on('lstart', async () => { await api('learn_start', { name: tidy($('aname').value) }); $('aname').value = ''; clearBox(); await show(); }, load);
on('lstep', async () => { const r = await api('learn_step', { shot, box }); await load(); await afterTap(); return r; });
on('lundo', () => api('learn_undo'), load); on('lsave', () => api('learn_save'), load); on('lcancel', () => api('learn_cancel'), load);
const pic = src => el('img', { className: 'pic', src, alt: '' });
const del = (k, name) => small('Delete', 'Delete ' + name, async () => { if (await ask('Delete ' + name + '?', 'You would have to teach it again.', 'Delete')) act(() => api('delete', { kind: k, name }), load); });
async function load() {
  state = await api('state'); const s = state;
  $('profile').replaceChildren(...s.profiles.map(p => new Option(p, p, false, p === s.profile)), new Option('Add another…', '+'));
  if (document.activeElement !== $('threshold')) $('threshold').value = s.threshold;
  $('learning').hidden = !s.learning; $('teachnew').hidden = !!s.learning;
  if (s.learning) { $('lname').textContent = s.learning.name; $('lsteps').replaceChildren(...s.learning.steps.length ? s.learning.steps.map(pic) : ['No steps yet.']); $('lundo').disabled = $('lsave').disabled = !s.learning.steps.length; }
  fill('actions', s.actions.map(a => el('li', {}, el('span', {}, a.name), el('div', { className: 'pics' }, ...a.steps.map(pic)),
    small('Try it', 'Try ' + a.name, async () => { if (await ask('Try ' + a.name + ' now?', 'It really taps the game.', 'Try it')) act(() => api('do', { name: a.name }), started); }), del('actions', a.name))), 'No actions yet.');
  fill('readings', s.readings.map(n => el('li', {}, el('span', {}, n), del('readings', n))), 'No numbers yet.');
  const K = { tap: 'tapped when seen', stop: 'stops the bot', home: 'main screen', see: 'for rules' };
  fill('pictures', s.pictures.map(p => el('li', {}, el('span', {}, p.name), pic(p.img), el('small', {}, K[p.kind]), del('pictures', p.name))), 'No pictures yet.');
  drawRules(); buttons(); if (lib && homeData) drawHome();
}

// ---- rules
const saveRules = text => act(() => api('rules', { text }), load);
function drawRules() {
  $('rtext').value = state.rules; $('rproblem').textContent = state.rules_problem; $('rproblem').hidden = !state.rules_problem;
  const L = state.rules.split('\n'), idx = L.map((l, i) => i).filter(i => L[i].split('#')[0].trim());
  fill('rlist', idx.map((i, n) => el('li', {}, el('span', {}, L[i].trim()),
    ...n ? [small('Move up', 'Move up', () => { const j = idx[n - 1];[L[i], L[j]] = [L[j], L[i]]; saveRules(L.join('\n')); })] : [],
    small('Delete', 'Delete rule', async () => { if (await ask('Delete this rule?', L[i].trim(), 'Delete')) { L.splice(i, 1); saveRules(L.join('\n')); } }))), 'No rules yet. Add your first one below.');
  for (const s of all('[data-list]')) options(s);   // keeps a half-made rule, but refreshes its choices
  if (!$('conds').children.length) addNum(); if (!$('dos').children.length) addDo();
}
const LISTS = { reading: () => state.readings.flatMap(r => [r, r + '_max']), picture: () => state.pictures.map(p => p.name).filter(n => /^[A-Za-z]/.test(n)), action: () => state.actions.map(a => a.name) };
function options(s) { const v = s.value, L = LISTS[s.dataset.list](), first = s.dataset.first; s.replaceChildren(...first || !L.length ? [new Option(first || 'None taught yet', '')] : [], ...L.map(n => new Option(n, n))); if (L.includes(v)) s.value = v; }
function pick(list, label, first = '') { const s = el('select', { ariaLabel: label }); s.dataset.list = list; s.dataset.first = first; options(s); return s; }
const drop = () => small('Remove', 'Remove check', e => e.target.parentNode.remove());
const choice = (label, items) => { const s = el('select', { ariaLabel: label }); items.forEach(([v, t]) => s.append(new Option(t, v))); return s; };
function addNum() { $('conds').append(el('div', { className: 'cond' }, pick('reading', 'Number'), choice('Comparison', ['<', '<=', '=', '>=', '>', '!='].map(o => [o, o])), el('input', { ariaLabel: 'Compare with', placeholder: '100, 50K or army_max' }), drop())); }
$('addnum').onclick = addNum;
$('addsee').onclick = () => $('conds').append(el('div', { className: 'cond see' }, choice('Showing or not', [['see', 'is showing'], ['not see', 'is not showing']]), pick('picture', 'Picture'), drop()));
function addDo() { const s = pick('action', 'Action', 'Choose action'); s.style.width = '200px'; s.onchange = () => { const k = [...$('dos').children]; k.filter((x, i) => !x.value && i < k.length - 1).forEach(x => x.remove()); if ($('dos').lastChild.value) addDo(); }; $('dos').append(s); }
on('addrule', async () => {
  const conds = [...$('conds').children].map(c => [...c.querySelectorAll('select,input')].map(i => i.value.trim())), dos = [...$('dos').children].map(s => s.value).filter(Boolean);
  if (!conds.length || conds.some(c => c.includes(''))) throw Error('Fill in every check, or remove the empty ones.');
  if (!dos.length) throw Error('Choose at least one action.');
  const n = Math.floor(+$('every').value); if (!(n >= 1)) throw Error('"At most every" must be 1 or more.');
  const r = await api('rules', { text: (state.rules.trim() + `\nwhen ${conds.map(c => c.join(' ')).join(' and ')} do ${dos.join(', ')} every ${n}${$('unit').value}`).trim() });
  $('conds').replaceChildren(); $('dos').replaceChildren(); return r;
}, load);
on('savetext', () => api('rules', { text: $('rtext').value }), load);
const run = dry => async () => { if (!dry && !await ask('Play by rules?', `The bot will tap the game for up to ${$('minutes').value} minutes. It stops only on purchase screens you have taught it.`, 'Start play')) return; await api('run', { dry, minutes: +$('minutes').value }); await started(); };
on('dry', run(true)); on('real', run(false));
on('look', async () => {
  const r = await api('look'); clearBox(); await show(r.shot);
  $('hits').replaceChildren(...r.pictures.filter(p => p.match).map(p => { const h = el('div', { className: 'hit' }, el('b', {}, p.name)); place(h, [p.x - (p.w >> 1), p.y - (p.h >> 1), p.w, p.h]); return h; }));
  const mark = (ok, y, n) => el('span', { className: ok ? 'yes' : 'hint', textContent: ok ? y : n });
  fill('seen', [...r.readings.map(x => el('li', {}, el('span', {}, x.name), el('small', {}, `saw "${x.text}"`), el('b', {}, x.value))),
    ...r.pictures.map(p => el('li', {}, el('span', {}, p.name), el('small', {}, 'match ' + p.score.toFixed(2)), mark(p.match, 'showing', 'not showing'))),
    ...r.rules.map(x => el('li', {}, el('span', {}, x.text), mark(x.holds, 'true now', 'not true')))], 'Nothing taught yet.');
  $('live').checked = false;
});

// ---- schedule
const DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
$('pdays').append(...DAYS.map((d, i) => el('label', {}, el('input', { type: 'checkbox', value: i, checked: true }), el('span', {}, d))));
function drawWhat() {
  const k = $('pkind').value, chosen = lib.scenarios.filter(s => ticked().includes(s.id)).map(s => s.name).join(', ');
  $('willplay').textContent = chosen ? 'Will play: ' + chosen + '.' : 'Tick at least one scenario below.';
  $('pmovesl').hidden = k !== 'ai'; $('pwhat').textContent = k === 'ai' ? 'Will play: ' + (chosen || 'nothing. Tick scenarios on the AI player page first') + '.' : 'Will play by the rules for these lessons.'; }
$('pkind').onchange = drawWhat;
async function loadSchedule() {
  const r = await api('schedule');
  fill('plans', r.items.map(s => el('li', {}, el('b', { style: 'font:600 24px Fredoka,sans-serif' }, s.time), el('span', {}, s.name, el('br'), el('small', {}, `${s.days.length === 7 ? 'Every day' : s.days.map(d => DAYS[d]).join(', ')}. ${s.kind === 'ai' ? `Up to ${s.moves} moves, ` : ''}${s.minutes} minutes, lessons for ${s.profile}.`)),
    small(s.on ? 'Turn off' : 'Turn on', '', () => act(() => api('schedule_save', { toggle: s.id }), loadSchedule)), small('Remove', 'Remove ' + s.time, () => act(() => api('schedule_save', { delete: s.id }), loadSchedule)))), 'Nothing planned yet.');
}
on('padd', async () => {
  const kind = $('pkind').value, scenarios = kind === 'ai' ? lib.scenarios.map(s => s.id).filter(i => ticked().includes(i)) : [];
  if (kind === 'ai' && !scenarios.length) throw Error('Tick scenarios on the AI player page first.');
  if (!await ask('Play by itself?', 'At this time the bot starts tapping the game without asking you again. Try the same scenarios by hand first.', 'Add to schedule')) return;
  return api('schedule_save', { kind, time: $('ptime').value, days: all('#pdays input:checked').map(i => +i.value), scenarios, moves: +$('pmoves').value, minutes: +$('pminutes').value });
}, loadSchedule);

// ---- history
async function loadHistory() {
  const h = await api('history'), most = Math.max(1, ...h.days.map(d => d.moves)), sum = k => h.days.reduce((a, d) => a + d[k], 0);
  $('days').replaceChildren(...h.days.map(d => { const i = el('i'); i.style.height = d.moves / most * 80 + 'px'; return el('div', {}, String(d.moves), i, d.day.slice(8) + '/' + d.day.slice(5, 7)); }));
  $('dsum').textContent = h.days.length ? `${num(sum('moves'))} moves, ${num(sum('in'))} tokens in and ${num(sum('out'))} out${sum('cost') ? `, about ${sum('cost').toFixed(2)} at most` : ''}.` : 'No AI moves yet.';
  fill('runs', h.runs.map(r => { const li = runRow(r); li.append(el('small', { style: 'flex-basis:100%' }, r.result)); return li; }), 'No runs yet.');
}
on('hclear', async () => { if (await ask('Clear all runs?', 'Their logs are deleted. The count of AI moves stays.', 'Clear')) return api('history_clear'); }, loadHistory);

// ---- settings
async function devices() {
  const s = state.serial; let d = [], problem = null;
  try { d = (await api('devices')).devices; } catch (e) { problem = e; }
  if (s && !d.some(x => x.name === s)) d.push({ name: s, state: 'not connected' });
  $('serial').replaceChildren(new Option(d.length ? 'Choose a device' : 'No device found', ''), ...d.map(x => new Option(x.name + (x.state === 'device' ? '' : ` (${x.state})`), x.name, false, x.name === s)));
  if (!s && d.length === 1 && d[0].state === 'device') { await api('settings', { serial: d[0].name }); state.serial = d[0].name; $('serial').value = d[0].name; await show(); }
  if (problem) throw problem;
}
function blank() { dropMove(); clearBox(); shot = null; $('shot').hidden = true; $('empty').hidden = false; $('seen').replaceChildren(); }
$('serial').onfocus = () => act(devices);
$('serial').onchange = () => act(async () => { await api('settings', { serial: $('serial').value }); blank(); await load(); if ($('serial').value) await show(); });
$('profile').onchange = async () => {
  let p = $('profile').value;
  if (p === '+') p = await ask('Name the new set of lessons', 'Use one set per device, because their screens differ in size.', 'Add', 'phone');
  if (p) await act(async () => { await api('settings', { profile: tidy(p) }); blank(); $('conds').replaceChildren(); $('dos').replaceChildren(); });
  await act(load); await act(devices);
};
on('connect', async () => { const a = await ask('Connect by address', 'In BlueStacks, turn on Android Debug Bridge in Settings and enter the address it shows. A USB phone or the Android Studio emulator appears by itself.', 'Connect', '127.0.0.1:5555'); if (!a) return; const r = await api('connect', { address: a }); await load(); await devices(); await show(); return r; });
$('threshold').onchange = () => act(() => api('settings', { threshold: +$('threshold').value }));
async function loadSettings() {
  homeData = await api('home'); const s = homeData.settings;
  $('gname').textContent = s.game ? 'Your game: ' + s.game : 'No game remembered yet.'; $('gopen').hidden = !s.game; $('daily').value = s.daily_moves; $('pin').value = s.price_in; $('pout').value = s.price_out;
  if (lib) drawHome();
}
on('gremember', () => api('game_remember'), loadSettings);
on('gopen', async () => { const r = await api('game_open'); await show(); return r; });
on('savelimits', () => api('my_settings', { daily_moves: +$('daily').value, price_in: +$('pin').value, price_out: +$('pout').value }), loadSettings);
async function loadAI() { ai = await api('ai_state'); $('prov').replaceChildren(...Object.entries(ai.providers).map(([k, p]) => new Option(p.title, k, false, k === ai.provider))); drawAI(); }
function drawAI() {
  const n = $('prov').value, p = ai.providers[n];
  $('basel').hidden = $('coordsl').hidden = n !== 'compatible'; $('effortl').hidden = n !== 'anthropic';
  $('base').value = p.base_url; $('model').value = p.model; $('effort').value = p.effort; $('coords').value = p.coords; $('key').value = '';
  $('key').placeholder = p.has_key ? 'Saved' : p.env_key ? 'Taken from this computer' : n === 'compatible' ? 'If the server needs one' : 'Paste your key';
  $('forget').hidden = !p.has_key; $('models').replaceChildren();
}
$('prov').onchange = drawAI;
async function saveAI() {
  const n = $('prov').value, b = { provider: n, model: $('model').value, key: $('key').value };
  if (n === 'compatible') { b.base_url = $('base').value; b.coords = $('coords').value; } if (n === 'anthropic') b.effort = $('effort').value;
  const r = await api('ai_save', b); dropMove(); await loadAI(); await loadSettings(); return r;
}
on('saveai', saveAI);
on('forget', async () => { const r = await api('ai_save', { provider: $('prov').value, forget_key: true }); await loadAI(); return r; });
on('loadmodels', async () => { await saveAI(); const r = await api('ai_models'); $('models').replaceChildren(...r.models.map(m => new Option(m, m))); $('model').focus(); return r; });
$('notify').checked = store.get('notify', false) && globalThis.Notification?.permission === 'granted';
$('notify').onchange = async () => {
  if ($('notify').checked && (!globalThis.Notification || await Notification.requestPermission() !== 'granted')) { $('notify').checked = false; say('Your browser does not allow notifications for this page.', true); }
  store.set('notify', $('notify').checked);
};
on('backup', async () => { const url = URL.createObjectURL(await (await post('backup')).blob()), d = new Date(); el('a', { href: url, download: `palmon-bot-${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}.zip` }).click(); setTimeout(() => URL.revokeObjectURL(url), 9000); });
$('restore').onclick = () => $('rfile').click();
$('rfile').onchange = async () => { const f = $('rfile').files[0]; $('rfile').value = ''; if (f && await ask('Restore this backup?', 'It replaces lessons, rules, scenarios and notes that have the same names.', 'Restore')) act(() => api('restore', f), async () => { await load(); await loadLib(); await loadSettings(); }); };

// ---- the bar that shows a run
let busy = false, dismissed = 0;
async function job() {
  if (busy) return; busy = true;
  try {
    const j = await api('job'), was = running, text = j.lines.join('\n'), log = $('log'), end = log.scrollTop + log.clientHeight > log.scrollHeight - 30;
    running = j.running; $('runbar').hidden = !j.title || (!running && dismissed === j.began); $('runbar').classList.toggle('done', !running);
    $('jobtitle').textContent = running ? j.title : j.attention ? 'Needs you' : 'Finished'; $('dismiss').onclick = () => { dismissed = j.began; $('runbar').hidden = true; };
    $('last').textContent = j.lines.filter(l => l.trim() && !l.startsWith('Tokens')).at(-1)?.trim() || 'Starting…';
    if (log.textContent !== text) { log.textContent = text; if (end) log.scrollTop = log.scrollHeight; }
    document.title = (running ? '▶ ' : j.attention ? 'Needs you: ' : '') + 'Palmon bot';
    if (was !== running) {
      buttons();
      if (was) {
        if ($('notify').checked) new Notification(j.attention ? 'The bot needs you' : 'The bot has finished', { body: j.lines.filter(l => l.trim() && !l.startsWith('Tokens')).at(-1) || '' });
        $('live').checked = false; await loadLib(); if (page === 'history') await loadHistory();
      }
      await loadHome();
    }
  } catch (e) { if (running) { running = false; say(e.message, true); buttons(); } }
  busy = false;
}
setInterval(job, 1000);
$('stop').onclick = () => act(async () => { await api('stop'); await job(); });
$('showlog').onclick = () => { const h = $('log').hidden = !$('log').hidden; $('showlog').textContent = h ? 'Show log' : 'Hide log'; $('showlog').setAttribute('aria-expanded', !h); if (!h) $('log').scrollTop = $('log').scrollHeight; };
setInterval(() => { if (page === 'home' && !document.hidden && state) loadHome().catch(() => {}); }, 60000);

history.scrollRestoration = 'manual';
setMode('watch'); buttons();
act(async () => {
  await load(); await loadLib(); await loadAI(); await loadSettings();
  go(PAGES[location.hash.slice(1)] ? location.hash.slice(1) : 'home'); await job();
  if (page !== 'settings') await devices().catch(() => {});
  drawHome(); if (state.serial) await show();
});
addEventListener('popstate', () => { const h = location.hash.slice(1); if (PAGES[h] && h !== page) go(h); });
