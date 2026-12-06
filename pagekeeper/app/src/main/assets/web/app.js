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
    { id: "d2", state: "saving", title: "https://news.example.org/climate-report-2026", site: "news.example.org",
      savedAt: Date.now() - 60e3, url: "https://news.example.org/climate-report-2026" },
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
    star: (id, on) => { if (Native) Native.star(id, on); else { const d = demo.find((x) => x.id === id); if (d) d.starred = on; } return on; },
    saveUrl: (u) => Native ? Native.saveUrl(u) : demo.unshift({ id: "x" + Date.now(), state: "saving", title: u, site: host(u), savedAt: Date.now(), url: u }),
    openOriginal: (u) => Native ? Native.openOriginal(u) : window.open(u, "_blank"),
    share: (u, t) => Native ? Native.share(u, t) : navigator.share && navigator.share({ url: u, title: t }),
  };

  // ---- helpers -------------------------------------------------------------
  const setDemoState = (id, s) => { const d = demo.find((x) => x.id === id); if (d) d.state = s; };
  const esc = (s) => (s == null ? "" : String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])));
  const host = (u) => { try { return new URL(u).hostname.replace(/^www\./, ""); } catch (e) { return u; } };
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
  const state = { view: "library", items: [], query: "", matchIds: null, current: null, mode: "reader",
    font: +(localStorage.getItem("font") || 18), theme: localStorage.getItem("theme") || "dark" };

  // ---- library -------------------------------------------------------------
  // Which saved pages to show: all of them, or — while searching — the ones that
  // match. On the device the native side searches the title AND the full article
  // text; in a plain browser we fall back to matching title/site/summary.
  function visibleItems() {
    const q = state.query.trim();
    if (!q) return state.items;
    if (state.matchIds) {
      const byId = new Map(state.items.map((it) => [it.id, it]));
      return state.matchIds.map((id) => byId.get(id)).filter(Boolean);
    }
    const lq = q.toLowerCase();
    return state.items.filter((it) =>
      (it.title || "").toLowerCase().includes(lq) || (it.site || "").toLowerCase().includes(lq) || (it.excerpt || "").toLowerCase().includes(lq));
  }
  function runSearch() {
    const q = state.query.trim();
    state.matchIds = (Native && q) ? (() => { try { return bridge.search(q); } catch (e) { return null; } })() : null;
    renderList();
  }
  function renderList() {
    const host2 = $("list");
    const items = visibleItems();
    $("empty").hidden = state.items.length > 0;
    $("searchwrap").style.display = state.items.length > 3 ? "" : "none";
    host2.replaceChildren();
    if (!items.length && state.query.trim()) {
      const n = document.createElement("div");
      n.className = "noresults";
      n.textContent = "No pages match “" + state.query.trim() + "”.";
      host2.append(n);
    }
    for (const it of items) host2.append(cardEl(it));
  }
  const STAR = `<svg viewBox="0 0 24 24"><path d="M12 3.5l2.6 5.3 5.9.9-4.2 4.1 1 5.8L12 17.9 6.7 20.7l1-5.8L3.5 9.7l5.9-.9L12 3.5z"/></svg>`;
  function cardEl(it) {
    const c = document.createElement("div");
    const hasImg = it.state === "ready" && it.image;
    c.className = "card" + (hasImg ? "" : " full");
    const saving = it.state === "saving", error = it.state === "error", paused = it.state === "paused";
    const busy = saving || error || paused;
    c.innerHTML =
      `<div class="c-main">
        <div class="c-site">${it.starred ? `<span class="star-badge" aria-label="Starred">${STAR}</span>` : ""}<span class="fav">${esc(initial(it.site))}</span>${esc(it.site || "")}</div>
        <h3 class="c-title">${esc(it.title || it.url)}</h3>
        ${it.excerpt ? `<div class="c-ex">${esc(it.excerpt)}</div>` : ""}
        <div class="c-foot">
          ${saving ? `<span class="chip saving"><span class="spin"></span> Saving…</span><button class="cact" data-act="pause">Pause</button>` : ""}
          ${paused ? `<span class="chip paused">Paused</span><button class="cact" data-act="resume">Resume</button>` : ""}
          ${error ? `<span class="chip error">Couldn’t save</span><button class="cact" data-act="retry">Retry</button>` : ""}
          ${it.readingMin && !busy ? `<span>${it.readingMin} min read</span>` : ""}
          <span>${ago(it.savedAt)}</span>
        </div>
      </div>
      ${hasImg ? `<img class="c-thumb" src="${esc(it.image)}" alt="" loading="lazy">` : ""}
      <button class="icon kebab" aria-label="More">
        <svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="2" fill="currentColor"/><circle cx="12" cy="12" r="2" fill="currentColor"/><circle cx="19" cy="12" r="2" fill="currentColor"/></svg>
      </button>`;
    c.querySelector(".kebab").addEventListener("click", (e) => { e.stopPropagation(); openMenu(it); });
    const act = c.querySelector(".cact");
    if (act) act.addEventListener("click", (e) => { e.stopPropagation(); cardAction(it, act.dataset.act); });
    c.addEventListener("click", () => {
      if (error) { cardAction(it, "retry"); return; }
      if (saving) { toast("Still saving…"); return; }
      if (paused) { toast("Paused — tap Resume to finish"); return; }
      openReader(it.id);
    });
    return c;
  }
  function cardAction(it, act) {
    if (act === "pause") { bridge.pause(it.id); it.state = "paused"; toast("Paused"); }
    else if (act === "resume") { bridge.resume(it.id); it.state = "saving"; toast("Resuming…"); }
    else if (act === "retry") { bridge.retry(it.id); it.state = "saving"; toast("Trying again…"); }
    renderList();
    clearTimeout(refresh._t); refresh._t = setTimeout(refresh, 2500);
  }

  // ---- reader --------------------------------------------------------------
  function openReader(id) {
    const data = bridge.read(id);
    if (!data || !data.meta) { toast("Couldn’t open this page"); return; }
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
    $("aFoot").innerHTML = `<a class="orig" id="footOrig">Open original on ${esc(m.site || host(m.url))}
      <svg viewBox="0 0 24 24" width="16" height="16"><path d="M14 4h6v6M20 4l-9 9" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg></a>`;
    $("footOrig").addEventListener("click", () => bridge.openOriginal(m.url));
    // Offline "Original" view, when we managed to archive the page as it was.
    $("segwrap").hidden = !m.hasOriginal;
    $("origFrame").removeAttribute("src");
    setMode("reader");
    applyReader();
    show("reader");
    $("reading").scrollTop = 0;
    document.scrollingElement.scrollTop = 0;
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
    if (orig && state.current) {
      const want = "/pages/" + state.current.id + "/original.html";
      if ($("origFrame").getAttribute("src") !== want) $("origFrame").setAttribute("src", want);
    }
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
    state.view = view;
    $("library").hidden = view !== "library";
    $("reader").hidden = view !== "reader";
    if (view === "library") {
      document.querySelector('meta[name=theme-color]').setAttribute("content", "#0f1726");
      $("origFrame").hidden = true; $("origFrame").removeAttribute("src"); $("reading").hidden = false;
      refresh();
    }
    window.scrollTo(0, 0);
  }
  function closeSheets() {
    ["aa", "menu", "add"].forEach((k) => { $(k + "Scrim").hidden = true; $(k === "aa" ? "aaPanel" : k === "menu" ? "menu" : "addSheet").classList.remove("open"); });
    setTimeout(() => ["aaPanel", "menu", "addSheet"].forEach((p) => { if (!$(p).classList.contains("open")) $(p).hidden = true; }), 300);
  }
  function openSheet(scrim, panel) { $(scrim).hidden = false; $(panel).hidden = false; requestAnimationFrame(() => $(panel).classList.add("open")); }

  let menuItem = null;
  function openMenu(it) {
    menuItem = it;
    $("miStarLabel").textContent = it && it.starred ? "Remove star" : "Star";
    $("miStar").classList.toggle("on", !!(it && it.starred));
    openSheet("menuScrim", "menu");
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
  $("backBtn").addEventListener("click", () => show("library"));
  $("aaBtn").addEventListener("click", () => openSheet("aaScrim", "aaPanel"));
  $("moreBtn").addEventListener("click", () => { menuItem = state.current; openSheet("menuScrim", "menu"); });
  $("aaScrim").addEventListener("click", closeSheets);
  $("menuScrim").addEventListener("click", closeSheets);
  $("addScrim").addEventListener("click", closeSheets);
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
  function openAdd() { $("addInput").value = ""; openSheet("addScrim", "addSheet"); setTimeout(() => $("addInput").focus(), 250); }
  $("addBtn").addEventListener("click", openAdd);
  $("addBtn2").addEventListener("click", openAdd);
  $("addCancel").addEventListener("click", closeSheets);
  $("addSave").addEventListener("click", () => {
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
  };
  addEventListener("scroll", onScroll, { passive: true });

  // ---- native hooks --------------------------------------------------------
  window.App = {
    reload() { refresh(); },
    open(id) { if (id) { try { openReader(id); } catch (e) {} } },
    back() {
      if (!$("aaScrim").hidden || !$("menuScrim").hidden || !$("addScrim").hidden) { closeSheets(); return true; }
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
  refresh();
})();
