// PageKeeper UI. Library of saved pages + an offline reader. Talks to the Android app
// through the Native bridge; falls back to a small demo set in a plain browser.
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const Native = window.Native;

  // ---- bridge (with a browser fallback for development) --------------------
  const demo = [
    { id: "d1", state: "ready", title: "The quiet craft of writing readable code", site: "example.com",
      byline: "By A. Developer", excerpt: "Clarity beats cleverness. A look at how small naming and structure choices add up.",
      savedAt: Date.now() - 3600e3, wordCount: 1400, readingMin: 6, image: null, url: "https://example.com/readable-code" },
    { id: "d2", state: "saving", stage: 3, note: "4 / 11 images", title: "https://news.example.org/climate-report-2026",
      site: "news.example.org", savedAt: Date.now() - 60e3, url: "https://news.example.org/climate-report-2026" },
  ];
  const demoHtml = "<p>Clarity beats cleverness. The best code reads like a short explanation of the problem it solves.</p><h2>Names carry weight</h2><p>A good name removes the need for a comment. A bad one invites a wrong guess.</p><blockquote>Write for the person who arrives at midnight with a pager going off.</blockquote><p>Structure is the other half: small functions, obvious data flow, few surprises.</p>";
  const bridge = {
    list: () => JSON.parse(Native ? Native.list() : JSON.stringify(demo)),
    search: (q) => Native ? JSON.parse(Native.search(q)) : null,
    read: (id) => JSON.parse(Native ? Native.read(id) : JSON.stringify({ meta: demo.find((d) => d.id === id), html: demoHtml })),
    remove: (id) => Native ? Native.remove(id) : (demo.splice(demo.findIndex((d) => d.id === id), 1)),
    retry: (id) => Native && Native.retry(id),
    resume: (id) => Native ? Native.resume(id) : setDemoState(id, "saving"),
    pause: (id) => Native ? Native.pause(id) : setDemoState(id, "paused"),
    markDone: (id) => { if (Native && Native.markDone) Native.markDone(id); else { const d = demo.find((x) => x.id === id); if (d) { d.state = "ready"; delete d.error; delete d.stage; } } },
    star: (id, on) => { if (Native) Native.star(id, on); else { const d = demo.find((x) => x.id === id); if (d) d.starred = on; } return on; },
    setGroup: (id, name) => { if (Native) Native.setGroup(id, name || ""); else { const d = demo.find((x) => x.id === id); if (d) d.group = name || undefined; } },
    setTitle: (id, t) => { if (Native) Native.setTitle(id, t); else { const d = demo.find((x) => x.id === id); if (d) d.title = t; } },
    setPos: (id, pos) => { if (Native) Native.setPos(id, pos); else { const d = demo.find((x) => x.id === id); if (d) d.pos = pos; } },
    setTags: (id, tags) => { if (Native) Native.setTags(id, JSON.stringify(tags)); else { const d = demo.find((x) => x.id === id); if (d) d.tags = tags.length ? tags : undefined; } },
    setRead: (id, on) => { if (Native) Native.setRead(id, on); else { const d = demo.find((x) => x.id === id); if (d) d.read = on || undefined; } },
    setBookmark: (id, frac) => { if (Native) Native.setBookmark(id, frac); else { const d = demo.find((x) => x.id === id); if (d) d.bookmark = frac < 0 ? undefined : frac; } },
    setRating: (id, n) => { if (Native) Native.setRating(id, n); else { const d = demo.find((x) => x.id === id); if (d) d.rating = n || undefined; } },
    saveUrl: (u) => Native ? Native.saveUrl(u) : demo.unshift({ id: "x" + Date.now(), state: "saving", title: u, site: host(u), savedAt: Date.now(), url: u }),
    addText: (title, html, text, md) => {
      if (Native && Native.addText) { Native.addText(title, html, text, !!md); return; }
      demo.unshift({ id: "x" + Date.now(), state: "ready", title: title, site: "note", savedAt: Date.now(), url: "",
        excerpt: (text || "").slice(0, 200), _html: html, _src: text, _md: !!md });
    },
    readSource: (id) => {
      if (Native && Native.readSource) { try { return JSON.parse(Native.readSource(id) || "{}"); } catch (e) { return {}; } }
      const d = demo.find((x) => x.id === id);
      return d && d._src != null ? { text: d._src, md: !!d._md } : {};
    },
    updateText: (id, title, html, text, md) => {
      if (Native && Native.updateText) { Native.updateText(id, title, html, text, !!md); return; }
      const d = demo.find((x) => x.id === id);
      if (d) { d.title = title; d._html = html; d._src = text; d._md = !!md; d.excerpt = (text || "").slice(0, 200); }
    },
    openOriginal: (u) => Native ? Native.openOriginal(u) : window.open(u, "_blank"),
    share: (u, t) => Native ? Native.share(u, t) : navigator.share && navigator.share({ url: u, title: t }),
    exportLibrary: () => { if (Native && Native.exportLibrary) Native.exportLibrary(); },
    importLibrary: () => { if (Native && Native.importLibrary) Native.importLibrary(); },
    getServer: () => (Native && Native.getServer) ? Native.getServer() : (localStorage.getItem("pk_server") || ""),
    setServer: (v) => { if (Native && Native.setServer) Native.setServer(v); else localStorage.setItem("pk_server", v || ""); },
    getToken: () => (Native && Native.getToken) ? Native.getToken() : (localStorage.getItem("pk_token") || ""),
    setToken: (v) => { if (Native && Native.setToken) Native.setToken(v); else localStorage.setItem("pk_token", v || ""); },
    syncNow: () => { if (Native && Native.syncNow) Native.syncNow(); },
    syncStatus: () => (Native && Native.getSyncStatus) ? Native.getSyncStatus() : "",
    openServerView: () => { if (Native && Native.openServerView) Native.openServerView(); },
  };

  // ---- helpers -------------------------------------------------------------
  const setDemoState = (id, s) => { const d = demo.find((x) => x.id === id); if (d) d.state = s; };
  const esc = (s) => (s == null ? "" : String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])));
  const host = (u) => { try { return new URL(u).hostname.replace(/^www\./, ""); } catch (e) { return u; } };
  const firstLine = (s) => (String(s || "").split(/\r?\n/).find((l) => l.trim()) || "").trim().slice(0, 120);

  // Inline Markdown on already-HTML-escaped text (so no raw HTML can slip through).
  function mdInline(s) {
    const codes = [];
    s = s.replace(/`([^`]+)`/g, (m, c) => { codes.push(c); return "\u0000" + (codes.length - 1) + "\u0000"; });
    s = s.replace(/\[([^\]]+)\]\(([^)\s"']+)\)/g, (m, t, u) =>
      /^(https?:|mailto:)/i.test(u) ? `<a href="${u}" rel="noopener noreferrer">${t}</a>` : m);
    s = s.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>").replace(/__([^_]+)__/g, "<strong>$1</strong>");
    s = s.replace(/\*([^*]+)\*/g, "<em>$1</em>").replace(/(^|[\s(])_([^_]+)_(?=[\s).,!?]|$)/g, "$1<em>$2</em>");
    return s.replace(/\u0000(\d+)\u0000/g, (m, i) => `<code>${codes[+i]}</code>`);
  }

  // Minimal, safe Markdown -> HTML (headings, lists, quotes, code, hr, links, bold/italic).
  function mdToHtml(src) {
    const lines = esc(src).replace(/\r\n?/g, "\n").split("\n");
    const out = []; let i = 0, para = [], listType = null, listItems = [];
    const flushPara = () => { if (para.length) { out.push("<p>" + mdInline(para.join(" ")) + "</p>"); para = []; } };
    const flushList = () => { if (listType) { out.push(`<${listType}>` + listItems.map((t) => "<li>" + mdInline(t) + "</li>").join("") + `</${listType}>`); listType = null; listItems = []; } };
    while (i < lines.length) {
      const line = lines[i];
      if (/^```/.test(line.trim())) {
        flushPara(); flushList(); const buf = []; i++;
        while (i < lines.length && !/^```/.test(lines[i].trim())) { buf.push(lines[i]); i++; }
        i++; out.push("<pre><code>" + buf.join("\n") + "</code></pre>"); continue;
      }
      const h = line.match(/^(#{1,6})\s+(.*)$/);
      if (h) { flushPara(); flushList(); const n = h[1].length; out.push(`<h${n}>` + mdInline(h[2].trim()) + `</h${n}>`); i++; continue; }
      if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) { flushPara(); flushList(); out.push("<hr>"); i++; continue; }
      const q = line.match(/^>\s?(.*)$/);
      if (q) { flushPara(); flushList(); out.push("<blockquote>" + mdInline(q[1]) + "</blockquote>"); i++; continue; }
      const ul = line.match(/^\s*[-*+]\s+(.*)$/), ol = line.match(/^\s*\d+[.)]\s+(.*)$/);
      if (ul || ol) { flushPara(); const t = ul ? "ul" : "ol"; if (listType && listType !== t) flushList(); listType = t; listItems.push(ul ? ul[1] : ol[1]); i++; continue; }
      if (!line.trim()) { flushPara(); flushList(); i++; continue; }
      para.push(line.trim()); i++;
    }
    flushPara(); flushList();
    return out.join("\n") || "<p></p>";
  }

  // Plain text -> HTML: blank lines split paragraphs, single newlines become <br>.
  function txtToHtml(src) {
    return esc(src).replace(/\r\n?/g, "\n").split(/\n{2,}/)
      .map((p) => (p.trim() ? "<p>" + p.replace(/\n/g, "<br>") + "</p>" : "")).join("\n") || "<p></p>";
  }

  // Rendered HTML -> editable plain text: used to seed the Edit box for a page that has no stored
  // source (a fetched article being edited for the first time). Blocks become paragraphs.
  function htmlToText(html) {
    const d = document.createElement("div");
    d.innerHTML = html || "";
    d.querySelectorAll("br").forEach((b) => b.replaceWith("\n"));
    d.querySelectorAll("p,div,li,h1,h2,h3,h4,h5,h6,blockquote,pre,tr").forEach((e) => e.append("\n\n"));
    return (d.textContent || "").replace(/[ \t]+\n/g, "\n").replace(/\n{3,}/g, "\n\n").trim();
  }
  function ago(ms) {
    const s = (Date.now() - ms) / 1000;
    if (s < 60) return "just now";
    if (s < 3600) return Math.round(s / 60) + " min ago";
    if (s < 86400) return Math.round(s / 3600) + " h ago";
    if (s < 7 * 86400) return Math.round(s / 86400) + " d ago";
    return new Date(ms).toLocaleDateString(undefined, { day: "numeric", month: "short" });
  }
  const initial = (s) => (s || "?").replace(/^www\./, "").charAt(0).toUpperCase();
  function toast(msg) {
    const t = $("toast"); t.hidden = false; t.textContent = msg; requestAnimationFrame(() => t.classList.add("show"));
    clearTimeout(toast._t); toast._t = setTimeout(() => { t.classList.remove("show"); setTimeout(() => (t.hidden = true), 250); }, 1900);
  }

  // ---- state ---------------------------------------------------------------
  const state = { view: "library", tab: "all", items: [], query: "", matchIds: null, current: null, mode: "reader", listScroll: 0,
    selecting: false, selected: new Set(), suppressClick: false, groupTargets: [], groupCurrent: null,
    bySite: localStorage.getItem("bySite") === "1",
    hideRead: localStorage.getItem("hideRead") === "1",
    hiddenTags: new Set(JSON.parse(localStorage.getItem("hiddenTags") || "[]")),
    autoScroll: false, scrollSpeed: Math.min(6, Math.max(1, +(localStorage.getItem("scrollSpeed") || 3))), rafId: 0, lastTs: 0, scrollAcc: 0,
    font: +(localStorage.getItem("font") || 18), theme: localStorage.getItem("theme") || "dark" };

  // Which groups are expanded (collapsed by default, so the library stays compact).
  const expanded = new Set(JSON.parse(localStorage.getItem("expandedGroups") || "[]"));
  const saveExpanded = () => localStorage.setItem("expandedGroups", JSON.stringify([...expanded]));
  // Which site headers are expanded, in the "By site" view.
  const expandedSites = new Set(JSON.parse(localStorage.getItem("expandedSites") || "[]"));
  const saveExpandedSites = () => localStorage.setItem("expandedSites", JSON.stringify([...expandedSites]));
  // First number in a title, for ordering chapters 1..x within a group.
  const numKey = (t) => { const m = String(t || "").match(/\d+/); return m ? +m[0] : Infinity; };
  const groupNames = () => [...new Set(state.items.map((i) => i.group).filter(Boolean))].sort((a, b) => a.localeCompare(b));
  // Effective order value — manual "pos" when set, else newest-first by savedAt. Smaller = higher.
  const ordOf = (it) => (typeof it.pos === "number") ? it.pos : -(it.savedAt || 0);
  // Every distinct tag in use, with how many pages carry it.
  function allTags() {
    const counts = new Map();
    for (const it of state.items) for (const t of (it.tags || [])) counts.set(t, (counts.get(t) || 0) + 1);
    return [...counts.entries()].sort((a, b) => a[0].localeCompare(b[0]));
  }

  // ---- library -------------------------------------------------------------
  // Which saved pages to show: all of them, or — while searching — the ones that
  // match. On the device the native side searches the title AND the full article
  // text; in a plain browser we fall back to matching title/site/summary.
  const tabMatch = (it) => state.tab === "all" ? true : state.tab === "read" ? !!it.read : it.bookmark != null;
  function visibleItems() {
    const q = state.query.trim();
    let items;
    if (!q) items = state.items;
    else if (state.matchIds) {
      const byId = new Map(state.items.map((it) => [it.id, it]));
      items = state.matchIds.map((id) => byId.get(id)).filter(Boolean);
    } else {
      const lq = q.toLowerCase();
      items = state.items.filter((it) =>
        [it.title, it.site, it.excerpt, it.group, ...(it.tags || [])]
          .some((f) => (f || "").toLowerCase().includes(lq)));
    }
    items = items.filter(tabMatch);
    // Hide read / hidden-tag filters apply while browsing, not while searching (a search — including
    // tapping a tag on a card — is an explicit request to see those pages).
    if (!q) {
      if (state.hideRead && state.tab !== "read") items = items.filter((it) => !it.read);
      if (state.hiddenTags.size) items = items.filter((it) => !(it.tags || []).some((t) => state.hiddenTags.has(t)));
    }
    return items;
  }
  const filtersActive = () => state.hideRead || state.hiddenTags.size > 0;
  function runSearch() {
    const q = state.query.trim();
    state.matchIds = (Native && q) ? (() => { try { return bridge.search(q); } catch (e) { return null; } })() : null;
    renderList();
  }
  function renderList() {
    const host2 = $("list");
    const searching = !!state.query.trim();
    const items = visibleItems();
    $("empty").hidden = state.items.length > 0;
    $("searchwrap").style.display = state.items.length > 3 && !state.selecting ? "" : "none";
    host2.replaceChildren();
    if (!items.length && state.items.length) {
      const n = document.createElement("div");
      n.className = "noresults";
      n.textContent = searching ? "No pages match “" + state.query.trim() + "”."
        : filtersActive() ? "Nothing to show with the current filter. Tap the funnel to change it."
        : state.tab === "read" ? "No pages marked read yet. Finish a page, or use ⋯ → Mark as read."
        : state.tab === "bookmarks" ? "No bookmarks yet. Open a page and tap the ribbon to save your spot."
        : "No saved pages yet.";
      host2.append(n);
      return;
    }
    // Flat list while searching, or on the Read / Bookmarks tabs.
    if (searching || state.tab !== "all") { for (const it of items) host2.append(cardEl(it)); return; }
    // "By site" view: one collapsible header per site, your manual groups nested inside.
    if (state.bySite) { for (const s of buildSiteEntries(items)) host2.append(siteEl(s)); return; }
    // The All tab lays out groups as collapsible headers, ungrouped pages as normal cards.
    for (const e of buildEntries(items)) host2.append(e.type === "group" ? groupEl(e) : cardEl(e.item));
  }
  // The site a page belongs to, taken from its original link's domain so every page from the
  // same site groups together (even older saves). Falls back to the stored site name, then host.
  function siteOf(it) {
    const d = host(it.url);
    if (d && d.includes(".")) return d;
    return (it.site || d || "Unknown").trim() || "Unknown";
  }
  // Group pages by the site they came from, most-recently-used site first.
  function buildSiteEntries(pages) {
    const map = new Map();
    for (const it of pages) {
      const s = siteOf(it);
      if (!map.has(s)) map.set(s, []);
      map.get(s).push(it);
    }
    return [...map.entries()]
      .map(([name, items]) => ({ name, items, recent: items.reduce((mx, i) => Math.max(mx, i.savedAt || 0), 0) }))
      .sort((a, b) => b.recent - a.recent);
  }
  // Order members by manual position when any has one, else by chapter number then save time.
  function memberOrder(members) {
    const manual = members.some((m) => typeof m.pos === "number");
    return members.slice().sort(manual
      ? (a, b) => ordOf(a) - ordOf(b)
      : (a, b) => (numKey(a.title) - numKey(b.title)) || (a.savedAt - b.savedAt));
  }
  // Build the display sequence: singles and group blocks, ordered by manual position / save time.
  function buildEntries(pages) {
    const sorted = pages.slice().sort((a, b) => ordOf(a) - ordOf(b));
    const groups = new Map();
    const entries = [];
    for (const it of sorted) {
      if (it.group) {
        let g = groups.get(it.group);
        if (!g) { g = { type: "group", name: it.group, items: [] }; groups.set(it.group, g); entries.push(g); }
        g.items.push(it);
      } else {
        entries.push({ type: "single", item: it });
      }
    }
    for (const e of entries) if (e.type === "group") e.items = memberOrder(e.items);
    return entries;
  }
  const flattenEntries = (entries) => entries.flatMap((e) => e.type === "single" ? [e.item.id] : e.items.map((m) => m.id));
  const CHEV = `<svg viewBox="0 0 24 24"><path d="M9 6l6 6-6 6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const DASH = `<svg viewBox="0 0 24 24"><path d="M6 12h12" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/></svg>`;
  function groupEl(g) {
    const members = g.items;
    const ids = members.map((m) => m.id);
    const open = expanded.has(g.name);
    const anyStar = members.some((m) => m.starred);
    const busy = members.filter((m) => m.state === "saving" || m.state === "paused" || m.state === "error").length;
    const selecting = state.selecting;
    const nSel = selecting ? ids.filter((id) => state.selected.has(id)).length : 0;
    const allSel = selecting && nSel === ids.length;
    const wrap = document.createElement("div");
    wrap.className = "group" + (open ? " open" : "");
    const head = document.createElement("div");
    head.className = "ghead" + (selecting ? " selectable" : "") + (allSel ? " picked" : "") + (nSel && !allSel ? " partial" : "");
    head.innerHTML =
      `${selecting ? `<span class="selmark">${allSel ? CHECK : (nSel ? DASH : "")}</span>` : `<span class="gchev">${CHEV}</span>`}
       <div class="gmeta">
         <div class="gname">${anyStar ? `<span class="star-badge">${STAR}</span>` : ""}${esc(g.name)}</div>
         <div class="gsub">${members.length} page${members.length > 1 ? "s" : ""}${busy ? ` · ${busy} in progress` : ""}</div>
       </div>
       <span class="gcount">${selecting && nSel ? nSel + "/" + members.length : members.length}</span>
       ${selecting ? "" : `<button class="icon gkebab" aria-label="Group options">
         <svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="2" fill="currentColor"/><circle cx="12" cy="12" r="2" fill="currentColor"/><circle cx="19" cy="12" r="2" fill="currentColor"/></svg>
       </button>`}`;
    head.addEventListener("click", (e) => {
      if (e.target.closest(".gkebab")) return;
      if (state.suppressClick) return;
      if (state.selecting) { toggleGroupSelect(ids); return; }
      toggleGroup(g.name);
    });
    const kb = head.querySelector(".gkebab");
    if (kb) kb.addEventListener("click", (e) => { e.stopPropagation(); openGroupMenu(g.name); });
    // Long-press a header to start selecting with its whole group (desktop: right-click).
    head.addEventListener("contextmenu", (e) => { e.preventDefault(); enterSelectIds(ids); });
    let lp;
    const clearLp = () => { if (lp) { clearTimeout(lp); lp = null; } };
    head.addEventListener("touchstart", () => { clearLp(); lp = setTimeout(() => { lp = null; enterSelectIds(ids); if (navigator.vibrate) navigator.vibrate(15); }, 450); }, { passive: true });
    ["touchend", "touchmove", "touchcancel"].forEach((ev) => head.addEventListener(ev, clearLp, { passive: true }));
    wrap.append(head);
    const body = document.createElement("div");
    body.className = "gbody";
    for (const m of members) body.append(cardEl(m));
    wrap.append(body);
    return wrap;
  }
  function toggleGroup(name) {
    if (expanded.has(name)) expanded.delete(name); else expanded.add(name);
    saveExpanded();
    const y = document.scrollingElement.scrollTop;
    renderList();
    document.scrollingElement.scrollTop = y;
  }
  // A site header in the "By site" view: a collapsible block holding every page from that
  // site, with any manual groups shown as nested headers inside it.
  function siteEl(site) {
    const ids = site.items.map((m) => m.id);
    const open = expandedSites.has(site.name);
    const selecting = state.selecting;
    const nSel = selecting ? ids.filter((id) => state.selected.has(id)).length : 0;
    const allSel = selecting && nSel === ids.length;
    const wrap = document.createElement("div");
    wrap.className = "group site" + (open ? " open" : "");
    const head = document.createElement("div");
    head.className = "ghead" + (selecting ? " selectable" : "") + (allSel ? " picked" : "") + (nSel && !allSel ? " partial" : "");
    head.innerHTML =
      `${selecting ? `<span class="selmark">${allSel ? CHECK : (nSel ? DASH : "")}</span>` : `<span class="gchev">${CHEV}</span>`}
       <span class="fav sfav">${esc(initial(site.name))}</span>
       <div class="gmeta">
         <div class="gname">${esc(site.name)}</div>
         <div class="gsub">${site.items.length} page${site.items.length > 1 ? "s" : ""}</div>
       </div>
       <span class="gcount">${selecting && nSel ? nSel + "/" + site.items.length : site.items.length}</span>`;
    head.addEventListener("click", () => {
      if (state.suppressClick) return;
      if (state.selecting) { toggleGroupSelect(ids); return; }
      toggleSite(site.name);
    });
    head.addEventListener("contextmenu", (e) => { e.preventDefault(); enterSelectIds(ids); });
    let lp;
    const clearLp = () => { if (lp) { clearTimeout(lp); lp = null; } };
    head.addEventListener("touchstart", () => { clearLp(); lp = setTimeout(() => { lp = null; enterSelectIds(ids); if (navigator.vibrate) navigator.vibrate(15); }, 450); }, { passive: true });
    ["touchend", "touchmove", "touchcancel"].forEach((ev) => head.addEventListener(ev, clearLp, { passive: true }));
    wrap.append(head);
    const body = document.createElement("div");
    body.className = "gbody";
    for (const e of buildEntries(site.items)) body.append(e.type === "group" ? groupEl(e) : cardEl(e.item));
    wrap.append(body);
    return wrap;
  }
  function toggleSite(name) {
    if (expandedSites.has(name)) expandedSites.delete(name); else expandedSites.add(name);
    saveExpandedSites();
    const y = document.scrollingElement.scrollTop;
    renderList();
    document.scrollingElement.scrollTop = y;
  }
  const STAR = `<svg viewBox="0 0 24 24"><path d="M12 3.5l2.6 5.3 5.9.9-4.2 4.1 1 5.8L12 17.9 6.7 20.7l1-5.8L3.5 9.7l5.9-.9L12 3.5z"/></svg>`;
  const CHECK = `<svg viewBox="0 0 24 24"><path d="M5 12.5l4.5 4.5L19 6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const RIBBON = `<svg viewBox="0 0 24 24"><path d="M7 4h10a1 1 0 0 1 1 1v15l-6-4-6 4V5a1 1 0 0 1 1-1z"/></svg>`;
  // The steps of a save, shown on the card so you can see where it is (or where it stuck).
  // Keep in sync with the STAGE_* constants in SaveWorker.kt.
  const STEPS = ["Fetching the page", "Reading the article", "Downloading images", "Saving the original copy", "Finishing up"];
  const ST_DOT = `<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="4" fill="currentColor"/></svg>`;
  const ST_X = `<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/></svg>`;
  const ST_PAUSE = `<svg viewBox="0 0 24 24"><path d="M9 6v12M15 6v12" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/></svg>`;
  // A vertical checklist: steps before the current one are done, the current one is live
  // (or failed / paused), and the rest wait. On error you can see exactly which step stopped.
  function stepsHtml(it) {
    const stage = it.stage || 1;
    const kind = it.state === "error" ? "fail" : it.state === "paused" ? "paused" : "active";
    let rows = "";
    STEPS.forEach((label, i) => {
      const n = i + 1;
      const cls = n < stage ? "done" : n === stage ? kind : "todo";
      const ic = cls === "done" ? CHECK : cls === "active" ? `<span class="spin"></span>`
        : cls === "fail" ? ST_X : cls === "paused" ? ST_PAUSE : ST_DOT;
      const note = (n === stage && it.note && cls !== "fail") ? ` <span class="st-note">${esc(it.note)}</span>` : "";
      rows += `<div class="st ${cls}"><span class="st-ic">${ic}</span><span class="st-lb">${esc(label)}${note}</span></div>`;
    });
    return `<div class="c-steps">${rows}</div>`;
  }
  function cardEl(it) {
    const c = document.createElement("div");
    const hasImg = it.state === "ready" && it.image;
    const selecting = state.selecting, picked = selecting && state.selected.has(it.id);
    c.className = "card" + (hasImg ? "" : " full") + (selecting ? " selectable" : "") + (picked ? " picked" : "") + (it.read ? " read" : "");
    const saving = it.state === "saving", error = it.state === "error", paused = it.state === "paused";
    const busy = saving || error || paused;
    c.innerHTML =
      `${selecting ? `<span class="selmark">${picked ? CHECK : ""}</span>` : ""}
      <div class="c-main">
        <div class="c-site">${it.starred ? `<span class="star-badge" aria-label="Starred">${STAR}</span>` : ""}${it.bookmark != null ? `<span class="bm-badge" aria-label="Bookmarked">${RIBBON}</span>` : ""}<span class="fav">${esc(initial(it.site))}</span>${esc(it.site || "")}</div>
        <h3 class="c-title">${esc(it.title || it.url)}</h3>
        ${it.excerpt ? `<div class="c-ex">${esc(it.excerpt)}</div>` : ""}
        ${(it.tags && it.tags.length) ? `<div class="c-tags">${it.tags.map((t) => `<span class="c-tag" data-tag="${esc(t)}">${esc(t)}</span>`).join("")}</div>` : ""}
        ${busy ? stepsHtml(it) : ""}
        <div class="c-foot">
          ${saving && !selecting ? `<button class="cact" data-act="pause">Pause</button>` : ""}
          ${paused ? `<span class="chip paused">Paused</span>${selecting ? "" : `<button class="cact" data-act="resume">Resume</button>`}` : ""}
          ${error ? `<span class="chip error">Couldn’t save</span>${selecting ? "" : `<button class="cact" data-act="retry">Retry</button>`}` : ""}
          ${it.read ? `<span class="chip read">✓ Read</span>` : ""}
          ${it.rating ? `<span class="rate-chip">${"★".repeat(it.rating)}<span class="rate-dim">${"★".repeat(5 - it.rating)}</span></span>` : ""}
          ${it.readingMin && !busy ? `<span>${it.readingMin} min read</span>` : ""}
          <span>${ago(it.savedAt)}</span>
        </div>
      </div>
      ${hasImg ? `<img class="c-thumb" src="${esc(it.image)}" alt="" loading="lazy">` : ""}
      ${selecting ? "" : `<button class="icon kebab" aria-label="More">
        <svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="2" fill="currentColor"/><circle cx="12" cy="12" r="2" fill="currentColor"/><circle cx="19" cy="12" r="2" fill="currentColor"/></svg>
      </button>`}`;
    const kb = c.querySelector(".kebab");
    if (kb) kb.addEventListener("click", (e) => { e.stopPropagation(); openMenu(it); });
    c.querySelectorAll(".c-tag").forEach((el) => el.addEventListener("click", (e) => {
      e.stopPropagation();
      if (state.selecting) { toggleSelect(it.id); return; }
      $("search").value = el.dataset.tag; state.query = el.dataset.tag; runSearch();
      document.scrollingElement.scrollTop = 0;
    }));
    const act = c.querySelector(".cact");
    if (act) act.addEventListener("click", (e) => { e.stopPropagation(); cardAction(it, act.dataset.act); });
    c.addEventListener("click", () => {
      if (state.suppressClick) return;
      if (state.selecting) { toggleSelect(it.id); return; }
      if (error) { cardAction(it, "retry"); return; }
      if (saving) { toast("Still saving…"); return; }
      if (paused) { toast("Paused — tap Resume to finish"); return; }
      openReader(it.id);
    });
    // Long-press to start selecting (desktop: right-click).
    c.addEventListener("contextmenu", (e) => { e.preventDefault(); enterSelect(it.id); });
    let lp;
    const clearLp = () => { if (lp) { clearTimeout(lp); lp = null; } };
    c.addEventListener("touchstart", () => { clearLp(); lp = setTimeout(() => { lp = null; enterSelect(it.id); if (navigator.vibrate) navigator.vibrate(15); }, 450); }, { passive: true });
    ["touchend", "touchmove", "touchcancel"].forEach((ev) => c.addEventListener(ev, clearLp, { passive: true }));
    return c;
  }
  function cardAction(it, act) {
    if (act === "pause") { bridge.pause(it.id); it.state = "paused"; toast("Paused"); }
    else if (act === "resume") { bridge.resume(it.id); it.state = "saving"; toast("Resuming…"); }
    else if (act === "retry") { bridge.retry(it.id); it.state = "saving"; toast("Trying again…"); }
    renderList();
    clearTimeout(refresh._t); refresh._t = setTimeout(refresh, 2500);
  }

  // ---- multi-select --------------------------------------------------------
  // Start selecting (or add to a running selection) with one or more pages.
  function enterSelectIds(ids) {
    if (!state.selecting) { state.selecting = true; state.selected = new Set(); }
    for (const id of ids) state.selected.add(id);
    // swallow the click that follows a long-press / the one that opened this
    state.suppressClick = true; setTimeout(() => (state.suppressClick = false), 450);
    updateSelUI();
    renderList();
  }
  const enterSelect = (id) => enterSelectIds([id]);
  function toggleSelect(id) {
    if (state.selected.has(id)) state.selected.delete(id); else state.selected.add(id);
    if (!state.selected.size) { exitSelect(); return; }
    updateSelUI();
    renderList();
  }
  // Selecting a group header toggles every page inside it at once.
  function toggleGroupSelect(ids) {
    const allOn = ids.every((id) => state.selected.has(id));
    if (allOn) ids.forEach((id) => state.selected.delete(id));
    else ids.forEach((id) => state.selected.add(id));
    if (!state.selected.size) { exitSelect(); return; }
    updateSelUI();
    renderList();
  }
  function exitSelect() {
    state.selecting = false; state.selected.clear();
    updateSelUI();
    renderList();
  }
  function updateSelUI() {
    const on = state.selecting;
    $("libbar").hidden = on;
    $("selbar").hidden = !on;
    $("searchwrap").style.display = on || state.items.length <= 3 ? "none" : "";
    const n = state.selected.size;
    $("selCount").textContent = n ? n + " selected" : "Select pages";
    $("selGroup").style.visibility = n ? "" : "hidden";
    $("selDelete").style.visibility = n ? "" : "hidden";
    updateSiteToggle();
  }
  // Delete every selected page (confirmed first, since it can't be undone).
  function confirmBulkDelete() {
    const n = state.selected.size;
    if (!n) return;
    $("confirmText").textContent = `Delete ${n} saved page${n > 1 ? "s" : ""}? This can’t be undone.`;
    openSheet("confirmScrim", "confirmSheet");
  }
  function doBulkDelete() {
    const ids = [...state.selected];
    const closingReader = state.current && ids.includes(state.current.id);
    for (const id of ids) bridge.remove(id);
    state.items = state.items.filter((it) => !ids.includes(it.id));
    closeSheets();
    exitSelect();
    toast(ids.length > 1 ? `${ids.length} pages deleted` : "Deleted");
    if (closingReader) show("library"); else refresh();
  }

  // ---- reader --------------------------------------------------------------
  function openReader(id) {
    const data = bridge.read(id);
    if (!data || !data.meta) { toast("Couldn’t open this page"); return; }
    stopAutoScroll(); // a freshly opened page starts paused
    if (state.view === "library") state.listScroll = document.scrollingElement.scrollTop; // remember place in the list
    state.current = data.meta;
    const m = data.meta;
    $("aKicker").innerHTML = `<span class="fav">${esc(initial(m.site))}</span>${esc(m.site || "")}${m.starred ? `<span class="star-badge">${STAR}</span>` : ""}`;
    $("aTitle").textContent = m.title || m.url;
    $("rbTitle").textContent = m.title || m.url;
    const meta = [];
    if (m.byline) meta.push(esc(m.byline));
    if (m.readingMin) meta.push(m.readingMin + " min read");
    meta.push("Saved " + ago(m.savedAt));
    $("aMeta").innerHTML = meta.join(" <span style='opacity:.4'>·</span> ");
    $("aBody").innerHTML = data.html || "<p>(No readable text was found on this page. Open the original to read it.)</p>";
    hookLinks($("aBody"));
    // Manual text / imported files have no source URL, so there's nothing to "open original" on.
    if (m.url) {
      $("aFoot").hidden = false;
      $("aFoot").innerHTML = `<a class="orig" id="footOrig">Open original on ${esc(m.site || host(m.url))}
        <svg viewBox="0 0 24 24" width="16" height="16"><path d="M14 4h6v6M20 4l-9 9" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg></a>`;
      $("footOrig").addEventListener("click", () => bridge.openOriginal(m.url));
    } else {
      $("aFoot").hidden = true;
      $("aFoot").innerHTML = "";
    }
    renderStars(m.rating || 0);
    updateBookmarkBtn();
    // Offline "Original" view, when we managed to archive the page as it was.
    $("segwrap").hidden = !m.hasOriginal;
    $("origFrame").removeAttribute("src");
    setMode("reader");
    applyReader();
    show("reader");
    // Resume at the saved bookmark, else start at the top.
    document.scrollingElement.scrollTop = 0;
    if (m.bookmark != null) {
      setTimeout(() => {
        const el = document.scrollingElement;
        el.scrollTop = Math.max(0, m.bookmark * (el.scrollHeight - el.clientHeight));
        toast("Back where you left off");
      }, 90);
    }
  }
  // 1–5 star rating row in the reader. Tap a star to set; tap the current rating to clear it.
  function renderStars(rating) {
    const box = $("aRate");
    box.replaceChildren();
    const label = document.createElement("span");
    label.className = "rate-label";
    label.textContent = rating ? "Your rating" : "Rate this";
    box.append(label);
    for (let i = 1; i <= 5; i++) {
      const b = document.createElement("button");
      b.className = "rstar" + (i <= rating ? " on" : "");
      b.innerHTML = STAR;
      b.setAttribute("aria-label", i + " star" + (i > 1 ? "s" : ""));
      b.addEventListener("click", () => setRating(i === rating ? 0 : i));
      box.append(b);
    }
  }
  function setRating(n) {
    if (!state.current) return;
    bridge.setRating(state.current.id, n);
    state.current.rating = n || undefined;
    renderStars(n);
    toast(n ? "Rated " + n + "/5" : "Rating cleared");
  }
  function updateBookmarkBtn() {
    $("bmBtn").classList.toggle("on", !!(state.current && state.current.bookmark != null));
  }
  function toggleBookmark() {
    if (!state.current) return;
    const has = state.current.bookmark != null;
    if (has) {
      bridge.setBookmark(state.current.id, -1);
      state.current.bookmark = undefined;
      toast("Bookmark removed");
    } else {
      const el = document.scrollingElement;
      const frac = (el.scrollHeight - el.clientHeight) > 0 ? el.scrollTop / (el.scrollHeight - el.clientHeight) : 0;
      bridge.setBookmark(state.current.id, frac);
      state.current.bookmark = frac;
      toast("Bookmarked your spot");
    }
    updateBookmarkBtn();
  }
  function markReadIfAtEnd() {
    const m = state.current;
    if (!m || m.read || state.view !== "reader" || state.mode !== "reader") return;
    const el = document.scrollingElement;
    if (el.scrollTop + el.clientHeight >= el.scrollHeight - 48) {
      bridge.setRead(m.id, true);
      m.read = true;
      toast("Marked as read");
    }
  }
  // Swap between the clean reader article and the archived original page (an iframe
  // loaded lazily from /pages/<id>/original.html, served from internal storage).
  function setMode(mode) {
    state.mode = mode;
    document.querySelectorAll("#seg button").forEach((b) => b.classList.toggle("on", b.dataset.mode === mode));
    const orig = mode === "original";
    $("reading").hidden = orig;
    $("origFrame").hidden = !orig;
    $("aaBtn").style.display = orig ? "none" : "";
    // Auto-scroll only drives the reader article (the original is an iframe we can't scroll).
    $("scrollBtn").style.display = orig ? "none" : "";
    if (orig) stopAutoScroll();
    if (orig && state.current) {
      const want = "/pages/" + state.current.id + "/original.html";
      if ($("origFrame").getAttribute("src") !== want) $("origFrame").setAttribute("src", want);
    }
  }

  // ---- auto-scroll ---------------------------------------------------------
  // Scroll the article down on its own, at an adjustable speed, for hands-free reading.
  const SPEED_PX = [0, 14, 26, 44, 70, 110, 170]; // px/second, indexed by level 1..6
  const PLAY_ICON = `<svg viewBox="0 0 24 24"><path d="M8 5v14l11-7z" fill="currentColor"/></svg>`;
  const PAUSE_ICON = `<svg viewBox="0 0 24 24"><path d="M8 5h3v14H8zM13 5h3v14h-3z" fill="currentColor"/></svg>`;
  function startAutoScroll() {
    if (state.view !== "reader" || state.mode !== "reader") return;
    const el = document.scrollingElement;
    if (el.scrollTop + el.clientHeight >= el.scrollHeight - 1) el.scrollTop = 0; // at the end — restart from top
    state.autoScroll = true; state.lastTs = 0; state.scrollAcc = 0;
    cancelAnimationFrame(state.rafId);
    state.rafId = requestAnimationFrame(autoStep);
    updateScrollUI();
  }
  function stopAutoScroll() {
    if (!state.autoScroll && !state.rafId) { updateScrollUI(); return; }
    state.autoScroll = false;
    cancelAnimationFrame(state.rafId); state.rafId = 0;
    updateScrollUI();
  }
  function toggleAutoScroll() { state.autoScroll ? stopAutoScroll() : startAutoScroll(); }
  function autoStep(ts) {
    if (!state.autoScroll) return;
    if (!state.lastTs) state.lastTs = ts;
    const dt = Math.min(0.05, (ts - state.lastTs) / 1000); state.lastTs = ts;
    const el = document.scrollingElement;
    state.scrollAcc += SPEED_PX[state.scrollSpeed] * dt;
    const step = Math.floor(state.scrollAcc);
    if (step >= 1) { el.scrollTop += step; state.scrollAcc -= step; }
    if (el.scrollTop + el.clientHeight >= el.scrollHeight - 1) { markReadIfAtEnd(); stopAutoScroll(); return; }
    state.rafId = requestAnimationFrame(autoStep);
  }
  function updateScrollUI() {
    const on = state.autoScroll;
    $("scrollBtn").classList.toggle("on", on);
    $("scrollBtn").innerHTML = on ? PAUSE_ICON : PLAY_ICON;
    $("autoBar").hidden = !on;
    $("abSpeed").textContent = "Speed " + state.scrollSpeed;
  }
  function setScrollSpeed(delta) {
    state.scrollSpeed = Math.min(6, Math.max(1, state.scrollSpeed + delta));
    localStorage.setItem("scrollSpeed", state.scrollSpeed);
    updateScrollUI();
  }
  function hookLinks(root) {
    root.querySelectorAll("a[href]").forEach((a) => {
      const href = a.getAttribute("href");
      a.addEventListener("click", (e) => { e.preventDefault(); if (/^https?:/.test(href)) bridge.openOriginal(href); });
    });
  }
  function applyReader() {
    const r = $("reader");
    r.dataset.theme = state.theme;
    r.style.setProperty("--fs", state.font + "px");
    document.querySelector('meta[name=theme-color]').setAttribute("content",
      { light: "#ffffff", sepia: "#f4ecd8", dark: "#11161f", black: "#000000" }[state.theme] || "#11161f");
    $("fontFill").style.width = ((state.font - 14) / (24 - 14)) * 100 + "%";
    document.querySelectorAll("#themes button").forEach((b) => b.classList.toggle("on", b.dataset.theme === state.theme));
  }

  // ---- navigation ----------------------------------------------------------
  function show(view) {
    const was = state.view;
    if (view !== "reader") stopAutoScroll(); // leaving the article
    state.view = view;
    $("library").hidden = view !== "library";
    $("reader").hidden = view !== "reader";
    if (view === "library") {
      document.querySelector('meta[name=theme-color]').setAttribute("content", "#0f1726");
      $("origFrame").hidden = true; $("origFrame").removeAttribute("src"); $("reading").hidden = false;
      refresh();
      // Coming back from a page: land where we were in the list.
      document.scrollingElement.scrollTop = was === "reader" ? (state.listScroll || 0) : 0;
    } else {
      document.scrollingElement.scrollTop = 0;
    }
  }
  const SHEETS = [["aaScrim", "aaPanel"], ["menuScrim", "menu"], ["gmenuScrim", "gmenu"], ["addScrim", "addSheet"],
    ["editScrim", "editSheet"], ["groupScrim", "groupSheet"], ["titleScrim", "titleSheet"], ["tagScrim", "tagSheet"],
    ["tagMgrScrim", "tagMgr"], ["filterScrim", "filterSheet"], ["confirmScrim", "confirmSheet"], ["settingsScrim", "settingsSheet"]];
  function closeSheets() {
    SHEETS.forEach(([s, p]) => { $(s).hidden = true; $(p).classList.remove("open"); });
    setTimeout(() => SHEETS.forEach(([, p]) => { if (!$(p).classList.contains("open")) $(p).hidden = true; }), 300);
  }
  function openSheet(scrim, panel) { $(scrim).hidden = false; $(panel).hidden = false; requestAnimationFrame(() => $(panel).classList.add("open")); }

  let menuItem = null;
  function openMenu(it) {
    menuItem = it;
    $("miStarLabel").textContent = it && it.starred ? "Remove star" : "Star";
    $("miStar").classList.toggle("on", !!(it && it.starred));
    $("miGroupLabel").textContent = it && it.group ? "Move to group…" : "Add to group…";
    $("miReadLabel").textContent = it && it.read ? "Mark as unread" : "Mark as read";
    $("miRead").classList.toggle("on", !!(it && it.read));
    // "Mark as done" only makes sense for a page that didn't finish (failed or paused): it clears
    // the error/paused state so a page you've since given text to reads like any saved page.
    $("miDone").style.display = (it && (it.state === "error" || it.state === "paused")) ? "" : "none";
    // Manual move only makes sense in the ordered library (All tab, not searching, not by-site).
    const canMove = state.view === "library" && state.tab === "all" && !state.query.trim() && !state.bySite;
    $("menu").querySelector(".mi-move").style.display = canMove ? "" : "none";
    openSheet("menuScrim", "menu");
  }

  // ---- a reusable single-line text sheet (rename a page, a group, a tag) ----
  // WebView has no prompt()/confirm(), so every bit of text entry goes through this sheet.
  let textSheetCb = null;
  function openTextSheet(title, value, placeholder, cb) {
    textSheetCb = cb;
    $("titleSheetTitle").textContent = title;
    $("titleInput").value = value || "";
    $("titleInput").placeholder = placeholder || "";
    openSheet("titleScrim", "titleSheet");
    setTimeout(() => { $("titleInput").focus(); $("titleInput").select(); }, 250);
  }
  function saveTextSheet() {
    const v = $("titleInput").value.trim();
    const cb = textSheetCb; textSheetCb = null;
    closeSheets();
    if (cb) cb(v);
  }
  // Rename one page (its display title).
  function openTitleSheet(it) {
    openTextSheet("Rename page", it.title || "", "Page title", (t) => {
      if (!t) return;
      bridge.setTitle(it.id, t);
      const src = state.items.find((x) => x.id === it.id); if (src) src.title = t;
      if (state.current && state.current.id === it.id) {
        state.current.title = t;
        $("aTitle").textContent = t; $("rbTitle").textContent = t;
      }
      toast("Renamed");
      refresh();
    });
  }

  // ---- edit a saved page's title + text ------------------------------------
  let editItem = null;
  function openEditSheet(it) {
    editItem = it;
    const src = bridge.readSource(it.id) || {};
    const hasSource = typeof src.text === "string";
    $("editTitle").value = it.title || "";
    // A note keeps its exact source; a fetched page is seeded from its readable text the first time.
    $("editBody").value = hasSource ? src.text : htmlToText(bridge.read(it.id).html || "");
    $("editMd").checked = !!src.md;
    $("editHint").hidden = hasSource || !it.url;
    $("editHint").textContent = "This replaces the saved text. Images and exact formatting from the original page aren’t kept — the original is still a tap away on the web.";
    openSheet("editScrim", "editSheet");
    setTimeout(() => $("editTitle").focus(), 250);
  }
  function saveEdit() {
    const it = editItem; if (!it) return;
    const title = $("editTitle").value.trim();
    const body = $("editBody").value;
    if (!body.trim()) { toast("Nothing to save"); return; }
    const md = $("editMd").checked;
    const html = md ? mdToHtml(body) : txtToHtml(body);
    const name = title || firstLine(body) || "Untitled";
    bridge.updateText(it.id, name, html, body, md);
    const src = state.items.find((x) => x.id === it.id);
    if (src) { src.title = name; src.excerpt = body.slice(0, 200); }
    if (state.current && state.current.id === it.id) {
      state.current.title = name;
      $("aTitle").textContent = name; $("rbTitle").textContent = name;
      $("aBody").innerHTML = html; hookLinks($("aBody"));
    }
    editItem = null;
    closeSheets(); toast("Saved"); setTimeout(refresh, 250);
  }

  // ---- manual ordering (move pages & groups up / down) ---------------------
  // Give every page an explicit position so the shown order sticks. Only the
  // positions that actually change are written back.
  function applyOrder(flatIds) {
    flatIds.forEach((id, i) => {
      const src = state.items.find((x) => x.id === id);
      if (src && src.pos !== i) { bridge.setPos(id, i); src.pos = i; }
    });
  }
  // Swap a whole entry (a single page, or a group block) with its neighbour.
  function moveEntry(matchFn, dir) {
    const entries = buildEntries(state.items);
    const i = entries.findIndex(matchFn);
    const j = i + dir;
    if (i < 0 || j < 0 || j >= entries.length) return false;
    [entries[i], entries[j]] = [entries[j], entries[i]];
    applyOrder(flattenEntries(entries));
    return true;
  }
  const moveSingle = (it, dir) => moveEntry((e) => e.type === "single" && e.item.id === it.id, dir);
  const moveGroup = (name, dir) => moveEntry((e) => e.type === "group" && e.name === name, dir);
  // Reorder a page within its own group (keeps the group where it is).
  function moveInGroup(it, dir) {
    const entries = buildEntries(state.items);
    const g = entries.find((e) => e.type === "group" && e.name === it.group);
    if (!g) return false;
    const i = g.items.findIndex((m) => m.id === it.id);
    const j = i + dir;
    if (j < 0 || j >= g.items.length) return false;
    [g.items[i], g.items[j]] = [g.items[j], g.items[i]];
    applyOrder(flattenEntries(entries));
    return true;
  }
  function movePage(it, dir) {
    const ok = it.group ? moveInGroup(it, dir) : moveSingle(it, dir);
    if (!ok) { toast(dir < 0 ? "Already at the top" : "Already at the bottom"); return; }
    keepScroll(refresh);
  }
  function moveGroupBy(dir) {
    if (!groupMenuName) return;
    const ok = moveGroup(groupMenuName, dir);
    if (!ok) { toast(dir < 0 ? "Already at the top" : "Already at the bottom"); return; }
    keepScroll(refresh);
  }
  const keepScroll = (fn) => { const y = document.scrollingElement.scrollTop; fn(); document.scrollingElement.scrollTop = y; };

  // ---- grouping ------------------------------------------------------------
  // Opens the picker for one page (from its ⋯ menu) or for all currently selected pages.
  function openGroupSheet(ids) {
    state.groupTargets = ids;
    if (!ids.length) return;
    const metas = ids.map((id) => state.items.find((x) => x.id === id)).filter(Boolean);
    const groups = new Set(metas.map((m) => m.group || ""));
    const common = groups.size === 1 ? [...groups][0] : "";
    state.groupCurrent = common || null;
    $("groupSheetTitle").textContent = ids.length > 1 ? `Group ${ids.length} pages` : (common ? "Move to group" : "Add to group");
    $("groupInput").value = "";
    $("groupRemove").hidden = !metas.some((m) => m.group);
    const chips = $("gchips");
    chips.replaceChildren();
    const names = groupNames();
    if (!names.length) {
      const h = document.createElement("div"); h.className = "ghint";
      h.textContent = "Name a group (e.g. its book title) to collect pages like chapters under one header.";
      chips.append(h);
    }
    for (const name of names) {
      const b = document.createElement("button");
      b.className = "gchip" + (name === common ? " on" : "");
      b.textContent = name;
      b.addEventListener("click", () => assignGroup(name));
      chips.append(b);
    }
    openSheet("groupScrim", "groupSheet");
  }
  function setGroupOn(ids, name) {
    for (const id of ids) {
      bridge.setGroup(id, name);
      const src = state.items.find((x) => x.id === id); if (src) { if (name) src.group = name; else src.group = undefined; }
    }
  }
  function assignGroup(name) {
    name = (name || "").trim();
    if (!name) { toast("Type a group name"); return; }
    const ids = state.groupTargets;
    setGroupOn(ids, name);
    expanded.add(name); saveExpanded(); // show it so the move is visible
    closeSheets();
    if (state.selecting) exitSelect();
    toast(ids.length > 1 ? `${ids.length} pages added to “${name}”` : `Added to “${name}”`);
    refresh();
  }
  function removeFromGroup() {
    const ids = state.groupTargets;
    setGroupOn(ids, "");
    closeSheets();
    if (state.selecting) exitSelect();
    toast("Removed from group");
    refresh();
  }

  // ---- a group header's menu (move / rename / ungroup) ---------------------
  let groupMenuName = null;
  function openGroupMenu(name) {
    groupMenuName = name;
    // Reordering groups is a feature of the ordered list, not the by-site view.
    $("gmenu").querySelector(".mi-move").style.display = state.bySite ? "none" : "";
    openSheet("gmenuScrim", "gmenu");
  }
  function openRenameGroup(name) {
    openTextSheet("Rename group", name, "Group name", (to) => {
      if (!to || to === name) return;
      for (const it of state.items) if (it.group === name) { bridge.setGroup(it.id, to); it.group = to; }
      if (expanded.delete(name)) { expanded.add(to); saveExpanded(); }
      toast("Renamed to “" + to + "”");
      refresh();
    });
  }
  function doUngroupAll(name) {
    for (const it of state.items) if (it.group === name) { bridge.setGroup(it.id, ""); it.group = undefined; }
    expanded.delete(name); saveExpanded();
    toast("Ungrouped “" + name + "”");
    refresh();
  }

  // ---- tags: per-page picker ------------------------------------------------
  let tagItem = null, tagDraft = [];
  function openTagSheet(it) {
    tagItem = it;
    tagDraft = (it.tags || []).slice();
    $("tagInput").value = "";
    renderTagChips();
    openSheet("tagScrim", "tagSheet");
  }
  function renderTagChips() {
    const box = $("tagChips");
    box.replaceChildren();
    const all = allTags().map((e) => e[0]);
    if (!tagDraft.length && !all.length) {
      const h = document.createElement("div"); h.className = "ghint";
      h.textContent = "Add tags to say what a page is about (e.g. “recipe”, “sci-fi”). Tap a tag on a card to find others like it.";
      box.append(h);
    }
    for (const t of tagDraft) {
      const b = document.createElement("button");
      b.className = "gchip on";
      b.innerHTML = esc(t) + ` <span class="chipx">×</span>`;
      b.addEventListener("click", () => { tagDraft = tagDraft.filter((x) => x !== t); renderTagChips(); });
      box.append(b);
    }
    for (const t of all) {
      if (tagDraft.includes(t)) continue;
      const b = document.createElement("button");
      b.className = "gchip";
      b.textContent = t;
      b.addEventListener("click", () => { tagDraft.push(t); renderTagChips(); });
      box.append(b);
    }
  }
  function addTagFromInput() {
    const v = $("tagInput").value.trim();
    if (!v) return;
    for (const part of v.split(",").map((s) => s.trim()).filter(Boolean))
      if (!tagDraft.includes(part)) tagDraft.push(part);
    $("tagInput").value = "";
    renderTagChips();
  }
  function saveTags() {
    if (!tagItem) return;
    addTagFromInput(); // fold in a tag typed but not yet entered
    bridge.setTags(tagItem.id, tagDraft);
    const next = tagDraft.length ? tagDraft.slice() : undefined;
    const src = state.items.find((x) => x.id === tagItem.id); if (src) src.tags = next;
    if (state.current && state.current.id === tagItem.id) state.current.tags = next;
    closeSheets();
    toast(tagDraft.length ? "Tags saved" : "Tags cleared");
    refresh();
  }

  // ---- tags: the manager (rename / delete a tag across all pages) ----------
  function openTagMgr() { renderTagMgr(); openSheet("tagMgrScrim", "tagMgr"); }
  const DEL = `<svg viewBox="0 0 24 24"><path d="M5 7h14M10 11v6M14 11v6M6 7l1 13a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1l1-13M9 7V4h6v3" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const PEN = `<svg viewBox="0 0 24 24"><path d="M4 20h4L18 10l-4-4L4 16v4zM14 6l4 4" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  function renderTagMgr() {
    const box = $("tagMgrList");
    box.replaceChildren();
    const tags = allTags();
    if (!tags.length) {
      const h = document.createElement("div"); h.className = "ghint";
      h.textContent = "No tags yet. Open a page’s ⋯ menu → Tags… to add some.";
      box.append(h);
      return;
    }
    for (const [name, count] of tags) {
      const row = document.createElement("div");
      row.className = "tagmgr-row";
      row.innerHTML =
        `<span class="tm-name">${esc(name)}</span>
         <span class="tm-count">${count}</span>
         <button class="tm-act" data-act="rename" aria-label="Rename tag">${PEN}</button>
         <button class="tm-act danger" data-act="delete" aria-label="Delete tag">${DEL}</button>`;
      row.querySelector('[data-act="rename"]').addEventListener("click", () => renameTag(name));
      row.querySelector('[data-act="delete"]').addEventListener("click", () => deleteTag(name));
      box.append(row);
    }
  }
  function writeTags(it, next) {
    bridge.setTags(it.id, next);
    it.tags = next.length ? next : undefined;
    if (state.current && state.current.id === it.id) state.current.tags = it.tags;
  }
  function renameTag(name) {
    openTextSheet("Rename tag", name, "Tag name", (to) => {
      if (!to || to === name) return;
      for (const it of state.items) {
        const tags = it.tags || []; if (!tags.includes(name)) continue;
        const next = [];
        for (const t of tags) { const nt = t === name ? to : t; if (!next.includes(nt)) next.push(nt); }
        writeTags(it, next);
      }
      toast("Tag renamed");
      refresh();
    });
  }
  function deleteTag(name) {
    for (const it of state.items) {
      const tags = it.tags || []; if (!tags.includes(name)) continue;
      writeTags(it, tags.filter((t) => t !== name));
    }
    toast("Tag removed");
    refresh();
    renderTagMgr();
  }

  // ---- filter: hide read pages / show-hide per tag -------------------------
  const EYE = `<svg viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="12" cy="12" r="2.6" fill="none" stroke="currentColor" stroke-width="2"/></svg>`;
  const EYEOFF = `<svg viewBox="0 0 24 24"><path d="M4 4l16 16" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M9.5 5.4A10 10 0 0 1 12 5c6.5 0 10 7 10 7a17 17 0 0 1-3 3.8M6.2 7.2A17 17 0 0 0 2 12s3.5 7 10 7a10 10 0 0 0 3.6-.7" fill="none" stroke="currentColor" stroke-width="2"/></svg>`;
  function updateFilterBtn() {
    const b = $("filterBtn"); if (!b) return;
    b.classList.toggle("on", filtersActive());
  }
  function openFilterSheet() { renderFilter(); openSheet("filterScrim", "filterSheet"); }
  function renderFilter() {
    $("fltHideRead").checked = state.hideRead;
    const box = $("fltTags");
    box.replaceChildren();
    const tags = allTags();
    if (!tags.length) {
      const h = document.createElement("div"); h.className = "ghint";
      h.textContent = "No tags yet. Open a page’s ⋯ menu → Tags… to add some, then hide or show them here.";
      box.append(h);
    }
    for (const [name, count] of tags) {
      const hidden = state.hiddenTags.has(name);
      const b = document.createElement("button");
      b.className = "gchip" + (hidden ? " hid" : "");
      b.innerHTML = `${esc(name)} <span class="chip-ct">${count}</span> <span class="chip-eye">${hidden ? EYEOFF : EYE}</span>`;
      b.setAttribute("aria-pressed", hidden ? "true" : "false");
      b.addEventListener("click", () => {
        if (state.hiddenTags.has(name)) state.hiddenTags.delete(name); else state.hiddenTags.add(name);
        localStorage.setItem("hiddenTags", JSON.stringify([...state.hiddenTags]));
        renderFilter(); updateFilterBtn(); renderList();
      });
      box.append(b);
    }
    $("fltReset").style.display = filtersActive() ? "" : "none";
  }

  // ---- data ----------------------------------------------------------------
  function refresh() {
    state.items = bridge.list();
    if (state.view === "library") renderList();
    // keep refreshing while something is still saving
    clearTimeout(refresh._t);
    if (state.items.some((i) => i.state === "saving")) refresh._t = setTimeout(refresh, 2500);
  }

  // ---- events --------------------------------------------------------------
  let searchT;
  $("search").addEventListener("input", (e) => { state.query = e.target.value; clearTimeout(searchT); searchT = setTimeout(runSearch, 150); });
  $("seg").addEventListener("click", (e) => { const b = e.target.closest("button"); if (b) setMode(b.dataset.mode); });
  $("tabs").addEventListener("click", (e) => {
    const b = e.target.closest(".tab"); if (!b) return;
    state.tab = b.dataset.tab;
    document.querySelectorAll("#tabs .tab").forEach((t) => t.classList.toggle("on", t === b));
    updateSiteToggle();
    document.scrollingElement.scrollTop = 0;
    renderList();
  });
  function updateSiteToggle() {
    const btn = $("siteToggle");
    btn.classList.toggle("on", state.bySite);
    btn.setAttribute("aria-pressed", state.bySite ? "true" : "false");
    // By-site grouping only applies to the All tab, and is hidden while selecting.
    btn.style.display = (state.tab === "all" && !state.selecting) ? "" : "none";
  }
  $("siteToggle").addEventListener("click", () => {
    state.bySite = !state.bySite;
    localStorage.setItem("bySite", state.bySite ? "1" : "0");
    updateSiteToggle();
    document.scrollingElement.scrollTop = 0;
    renderList();
  });
  $("bmBtn").addEventListener("click", toggleBookmark);
  $("backBtn").addEventListener("click", () => show("library"));
  $("aaBtn").addEventListener("click", () => openSheet("aaScrim", "aaPanel"));
  $("scrollBtn").addEventListener("click", toggleAutoScroll);
  $("abSlower").addEventListener("click", () => setScrollSpeed(-1));
  $("abFaster").addEventListener("click", () => setScrollSpeed(1));
  $("abStop").addEventListener("click", stopAutoScroll);
  // A touch on the article hands control back to you: auto-scroll pauses.
  $("reading").addEventListener("touchstart", () => { if (state.autoScroll) stopAutoScroll(); }, { passive: true });
  $("reading").addEventListener("mousedown", () => { if (state.autoScroll) stopAutoScroll(); });
  $("moreBtn").addEventListener("click", () => openMenu(state.current));
  $("aaScrim").addEventListener("click", closeSheets);
  $("menuScrim").addEventListener("click", closeSheets);
  $("addScrim").addEventListener("click", closeSheets);
  $("groupScrim").addEventListener("click", closeSheets);
  $("gmenuScrim").addEventListener("click", closeSheets);
  $("tagScrim").addEventListener("click", closeSheets);
  $("tagMgrScrim").addEventListener("click", closeSheets);
  $("selCancel").addEventListener("click", exitSelect);
  $("selGroup").addEventListener("click", () => { if (state.selected.size) openGroupSheet([...state.selected]); });
  $("selDelete").addEventListener("click", () => { if (state.selected.size) confirmBulkDelete(); });
  $("confirmScrim").addEventListener("click", closeSheets);
  $("confirmCancel").addEventListener("click", closeSheets);
  $("confirmDelete").addEventListener("click", doBulkDelete);
  // group header menu
  $("gMoveUp").addEventListener("click", () => { closeSheets(); moveGroupBy(-1); });
  $("gMoveDown").addEventListener("click", () => { closeSheets(); moveGroupBy(1); });
  $("gRename").addEventListener("click", () => { const n = groupMenuName; $("gmenuScrim").hidden = true; $("gmenu").classList.remove("open"); openRenameGroup(n); });
  $("gUngroup").addEventListener("click", () => { closeSheets(); doUngroupAll(groupMenuName); });
  $("fontPlus").addEventListener("click", () => { state.font = Math.min(24, state.font + 1); localStorage.setItem("font", state.font); applyReader(); });
  $("fontMinus").addEventListener("click", () => { state.font = Math.max(14, state.font - 1); localStorage.setItem("font", state.font); applyReader(); });
  $("themes").addEventListener("click", (e) => { const b = e.target.closest("button"); if (!b) return; state.theme = b.dataset.theme; localStorage.setItem("theme", state.theme); applyReader(); });
  $("miStar").addEventListener("click", () => {
    if (!menuItem) return;
    const on = !menuItem.starred;
    bridge.star(menuItem.id, on);
    menuItem.starred = on;
    if (state.current && state.current.id === menuItem.id) state.current.starred = on;
    closeSheets();
    toast(on ? "Starred" : "Star removed");
    refresh();
  });
  $("miGroup").addEventListener("click", () => { $("menuScrim").hidden = true; $("menu").classList.remove("open"); if (menuItem) openGroupSheet([menuItem.id]); });
  $("miTags").addEventListener("click", () => { const it = menuItem; $("menuScrim").hidden = true; $("menu").classList.remove("open"); if (it) openTagSheet(it); });
  $("miMoveUp").addEventListener("click", () => { const it = menuItem; closeSheets(); if (it) movePage(it, -1); });
  $("miMoveDown").addEventListener("click", () => { const it = menuItem; closeSheets(); if (it) movePage(it, 1); });
  $("groupSave").addEventListener("click", () => assignGroup($("groupInput").value));
  $("groupRemove").addEventListener("click", () => removeFromGroup());
  $("groupInput").addEventListener("keydown", (e) => { if (e.key === "Enter") $("groupSave").click(); });
  $("miRead").addEventListener("click", () => {
    if (!menuItem) return;
    const on = !menuItem.read;
    bridge.setRead(menuItem.id, on);
    menuItem.read = on || undefined;
    if (state.current && state.current.id === menuItem.id) state.current.read = menuItem.read;
    closeSheets();
    toast(on ? "Marked as read" : "Marked as unread");
    refresh();
  });
  $("miRename").addEventListener("click", () => { $("menuScrim").hidden = true; $("menu").classList.remove("open"); if (menuItem) openTitleSheet(menuItem); });
  $("miEdit").addEventListener("click", () => { $("menuScrim").hidden = true; $("menu").classList.remove("open"); if (menuItem) openEditSheet(menuItem); });
  $("miDone").addEventListener("click", () => {
    const it = menuItem;
    closeSheets();
    if (!it) return;
    bridge.markDone(it.id);
    const src = state.items.find((x) => x.id === it.id);
    if (src) { src.state = "ready"; delete src.error; delete src.stage; delete src.note; }
    if (state.current && state.current.id === it.id) state.current.state = "ready";
    toast("Marked as done");
    setTimeout(refresh, 250);
  });
  $("editCancel").addEventListener("click", () => { editItem = null; closeSheets(); });
  $("editScrim").addEventListener("click", () => { editItem = null; closeSheets(); });
  $("editSave").addEventListener("click", saveEdit);
  $("titleCancel").addEventListener("click", closeSheets);
  $("titleScrim").addEventListener("click", closeSheets);
  $("titleSave").addEventListener("click", saveTextSheet);
  $("titleInput").addEventListener("keydown", (e) => { if (e.key === "Enter") saveTextSheet(); });
  // tags
  $("tagMgrBtn").addEventListener("click", openTagMgr);
  $("filterBtn").addEventListener("click", openFilterSheet);
  $("filterScrim").addEventListener("click", closeSheets);
  $("fltDone").addEventListener("click", closeSheets);
  $("fltHideRead").addEventListener("change", (e) => {
    state.hideRead = e.target.checked;
    localStorage.setItem("hideRead", state.hideRead ? "1" : "0");
    updateFilterBtn(); renderFilter(); renderList();
  });
  $("fltReset").addEventListener("click", () => {
    state.hideRead = false; state.hiddenTags.clear();
    localStorage.setItem("hideRead", "0"); localStorage.setItem("hiddenTags", "[]");
    updateFilterBtn(); renderFilter(); renderList();
  });
  $("tagSave").addEventListener("click", saveTags);
  $("tagInput").addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); addTagFromInput(); } });
  $("tagManageBtn").addEventListener("click", () => { $("tagScrim").hidden = true; $("tagSheet").classList.remove("open"); openTagMgr(); });
  $("miOriginal").addEventListener("click", () => { closeSheets(); if (menuItem) bridge.openOriginal(menuItem.url); });
  $("miShare").addEventListener("click", () => { closeSheets(); if (menuItem) bridge.share(menuItem.url, menuItem.title || ""); });
  $("miDelete").addEventListener("click", () => {
    closeSheets();
    if (!menuItem) return;
    const id = menuItem.id, wasCurrent = state.current && state.current.id === id;
    bridge.remove(id);
    toast("Deleted");
    if (wasCurrent) show("library"); else refresh();
  });
  // settings: backup & sync
  function openSettings() {
    try { $("serverInput").value = bridge.getServer() || ""; } catch (e) { $("serverInput").value = ""; }
    try { $("tokenInput").value = bridge.getToken() || ""; } catch (e) { $("tokenInput").value = ""; }
    try { $("syncStatus").textContent = bridge.syncStatus() || ""; } catch (e) { $("syncStatus").textContent = ""; }
    openSheet("settingsScrim", "settingsSheet");
  }
  function saveSync() {
    bridge.setServer($("serverInput").value.trim());
    bridge.setToken($("tokenInput").value.trim());
  }
  $("settingsBtn").addEventListener("click", openSettings);
  $("settingsScrim").addEventListener("click", closeSheets);
  $("exportBtn").addEventListener("click", () => { bridge.exportLibrary(); closeSheets(); });
  $("importBtn").addEventListener("click", () => { bridge.importLibrary(); closeSheets(); });
  $("serverSave").addEventListener("click", () => { saveSync(); closeSheets(); toast("Saved"); });
  $("syncNowBtn").addEventListener("click", () => {
    saveSync();
    bridge.syncNow();
    $("syncStatus").textContent = "Syncing…";
    toast("Syncing…");
    // reflect the result shortly after, and refresh the library
    let n = 0;
    const poll = setInterval(() => {
      n++;
      try { $("syncStatus").textContent = bridge.syncStatus() || ""; } catch (e) {}
      refresh();
      if (n >= 8) clearInterval(poll);
    }, 1500);
  });
  $("serverInput").addEventListener("keydown", (e) => { if (e.key === "Enter") $("tokenInput").focus(); });
  $("tokenInput").addEventListener("keydown", (e) => { if (e.key === "Enter") $("serverSave").click(); });
  $("viewServerBtn").addEventListener("click", () => {
    if (!$("serverInput").value.trim()) { toast("Set a sync server first"); return; }
    saveSync();
    bridge.openServerView();
  });

  let addMode = "link";
  function setAddMode(mode) {
    addMode = mode;
    for (const b of $("addModes").querySelectorAll(".addsegbtn")) b.classList.toggle("on", b.dataset.addmode === mode);
    $("addLinkPane").hidden = mode !== "link";
    $("addTextPane").hidden = mode !== "text";
  }
  function openAdd() {
    $("addInput").value = ""; $("addTitle").value = ""; $("addBody").value = ""; $("addMd").checked = false;
    setAddMode("link");
    openSheet("addScrim", "addSheet");
    setTimeout(() => $("addInput").focus(), 250);
  }
  $("addBtn").addEventListener("click", openAdd);
  $("addBtn2").addEventListener("click", openAdd);
  $("addCancel").addEventListener("click", closeSheets);
  for (const b of $("addModes").querySelectorAll(".addsegbtn")) {
    b.addEventListener("click", () => {
      setAddMode(b.dataset.addmode);
      setTimeout(() => (b.dataset.addmode === "text" ? $("addTitle") : $("addInput")).focus(), 60);
    });
  }

  // Load a .txt / .md file into the Text form (read in the browser; no upload needed).
  $("addFileBtn").addEventListener("click", () => $("addFile").click());
  $("addFile").addEventListener("change", () => {
    const f = $("addFile").files && $("addFile").files[0];
    if (!f) return;
    const r = new FileReader();
    r.onload = () => {
      const name = (f.name || "").replace(/\.(txt|md|markdown)$/i, "");
      if (!$("addTitle").value.trim()) $("addTitle").value = name;
      $("addBody").value = String(r.result || "");
      $("addMd").checked = /\.(md|markdown)$/i.test(f.name || "");
      setAddMode("text");
    };
    r.onerror = () => toast("Couldn’t read that file");
    r.readAsText(f);
    $("addFile").value = "";
  });

  function saveText() {
    const title = $("addTitle").value.trim();
    const body = $("addBody").value;
    if (!body.trim()) { toast("Nothing to save"); return; }
    const md = $("addMd").checked;
    const html = md ? mdToHtml(body) : txtToHtml(body);
    const name = title || firstLine(body) || "Untitled";
    bridge.addText(name, html, body, md);
    closeSheets(); toast("Added"); setTimeout(refresh, 250);
  }
  $("addSave").addEventListener("click", () => {
    if (addMode === "text") { saveText(); return; }
    const u = $("addInput").value.trim();
    if (!u) return;
    bridge.saveUrl(u); closeSheets(); toast("Saving page…"); setTimeout(refresh, 300);
  });
  $("addInput").addEventListener("keydown", (e) => { if (e.key === "Enter") $("addSave").click(); });

  // sticky-bar shadow on scroll
  const onScroll = () => {
    const y = document.scrollingElement.scrollTop;
    $("libbar").classList.toggle("solid", y > 4);
    $("readerbar").classList.toggle("solid", y > 60);
    if (state.view === "reader") markReadIfAtEnd();
  };
  addEventListener("scroll", onScroll, { passive: true });

  // ---- native hooks --------------------------------------------------------
  window.App = {
    reload() { refresh(); },
    open(id) { if (id) { try { openReader(id); } catch (e) {} } },
    back() {
      if (SHEETS.some(([s]) => !$(s).hidden)) { closeSheets(); return true; }
      if (state.selecting) { exitSelect(); return true; }
      if (state.view === "reader" && state.mode === "original") { setMode("reader"); return true; }
      if (state.view === "reader") { show("library"); return true; }
      return false;
    },
    insets(top, bottom) {
      document.documentElement.style.setProperty("--sat", top + "px");
      document.documentElement.style.setProperty("--sab", bottom + "px");
    },
  };

  // ---- start ---------------------------------------------------------------
  applyReader();
  updateSiteToggle();
  updateFilterBtn();
  refresh();
})();
