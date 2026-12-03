// Weather station dashboard - no build step, no dependencies.
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const SVGNS = "http://www.w3.org/2000/svg";
  const ICON = { sunny: "☀️", partly_cloudy: "⛅", cloudy: "☁️", showers: "🌦️", rain: "🌧️", storm: "⛈️" };
  const COND = { sunny: "Sunny", partly_cloudy: "Partly cloudy", cloudy: "Cloudy", showers: "Showers", rain: "Rain", storm: "Storm" };
  const METRICS = [
    { key: "temperature", title: "Temperature", unit: "°C", dec: 1 },
    { key: "humidity", title: "Relative humidity", unit: "%", dec: 0 },
    { key: "pressure_sea", title: "Pressure (sea level)", unit: "hPa", dec: 1 },
    { key: "lux", title: "Light", unit: "lx", dec: 0 },
  ];
  const state = { hours: 72, device: null, src: "server", data: null, fc: null, table: false };

  // ---------------------------------------------------------------- helpers
  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function svg(tag, attrs, parent) {
    const e = document.createElementNS(SVGNS, tag);
    for (const k in attrs) e.setAttribute(k, attrs[k]);
    if (parent) parent.appendChild(e);
    return e;
  }
  const fmt = (v, d) => (v == null || isNaN(v) ? "–" : Number(v).toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d }));
  const fmtTime = (ts, withDate) => new Date(ts * 1000).toLocaleString(undefined, withDate ? { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" } : { hour: "2-digit", minute: "2-digit" });
  function ago(ts) {
    const s = Date.now() / 1000 - ts;
    if (s < 90) return "just now";
    if (s < 3600) return Math.round(s / 60) + " min ago";
    if (s < 86400) return Math.round(s / 3600) + " h ago";
    return Math.round(s / 86400) + " days ago";
  }
  async function getJSON(url) {
    const r = await fetch(url);
    if (!r.ok) throw new Error(url + " -> " + r.status);
    return r.json();
  }
  function niceTicks(min, max, count) {
    if (min === max) { min -= 1; max += 1; }
    const span = max - min;
    const step0 = span / count;
    const mag = Math.pow(10, Math.floor(Math.log10(step0)));
    const norm = step0 / mag;
    const step = (norm >= 5 ? 10 : norm >= 2 ? 5 : norm >= 1 ? 2 : 1) * mag;
    const lo = Math.floor(min / step) * step, hi = Math.ceil(max / step) * step;
    const ticks = [];
    for (let v = lo; v <= hi + step / 2; v += step) ticks.push(+v.toFixed(10));
    return { lo, hi, ticks };
  }
  const compact = (v) => (Math.abs(v) >= 10000 ? (v / 1000).toLocaleString(undefined, { maximumFractionDigits: 0 }) + "K" : v.toLocaleString(undefined, { maximumFractionDigits: 2 }));

  // ---------------------------------------------------------------- tooltip
  const tip = $("tip");
  function showTip(x, y, rows) {
    tip.replaceChildren(...rows);
    tip.hidden = false;
    const w = tip.offsetWidth, h = tip.offsetHeight;
    let left = x + 14, top = y - h - 10;
    if (left + w > window.innerWidth - 8) left = x - w - 14;
    if (top < 8) top = y + 16;
    tip.style.left = left + "px";
    tip.style.top = top + "px";
  }
  const hideTip = () => (tip.hidden = true);

  // ---------------------------------------------------------------- chart
  function lineChart(host, metric, rows) {
    host.replaceChildren();
    const box = el("div", "chart");
    box.append(el("h3", null, metric.title + " (" + metric.unit + ")"));
    host.append(box);
    const pts = rows.filter((r) => r[metric.key] != null).map((r) => ({ ts: r.ts, v: r[metric.key] }));
    const W = Math.max(280, host.clientWidth || 480), H = 200;
    const m = { l: 46, r: 56, t: 10, b: 24 };
    const s = svg("svg", { viewBox: `0 0 ${W} ${H}`, role: "img", "aria-label": metric.title + " history" }, box);
    if (!pts.length) {
      svg("text", { x: W / 2, y: H / 2, "text-anchor": "middle", class: "empty" }, s).textContent = "No data in this range";
      return;
    }
    const t0 = state.data.from, t1 = state.data.to;
    let vmin = Math.min(...pts.map((p) => p.v)), vmax = Math.max(...pts.map((p) => p.v));
    const pad = (vmax - vmin) * 0.08 || 1;
    const yt = niceTicks(metric.key === "lux" || metric.key === "humidity" ? Math.max(0, vmin - pad) : vmin - pad, vmax + pad, 4);
    const X = (ts) => m.l + ((ts - t0) / (t1 - t0)) * (W - m.l - m.r);
    const Y = (v) => m.t + (1 - (v - yt.lo) / (yt.hi - yt.lo)) * (H - m.t - m.b);

    const grid = svg("g", { class: "grid" }, s);
    const axis = svg("g", { class: "axis" }, s);
    yt.ticks.forEach((v) => {
      svg("line", { x1: m.l, x2: W - m.r, y1: Y(v), y2: Y(v) }, grid);
      svg("text", { x: m.l - 8, y: Y(v) + 4, "text-anchor": "end" }, axis).textContent = compact(v);
    });
    // x ticks: days or hours
    const spanH = (t1 - t0) / 3600;
    const stepH = spanH <= 26 ? 6 : spanH <= 80 ? 12 : spanH <= 200 ? 24 : spanH <= 800 ? 24 * 7 : 24 * 14;
    const tzOff = -new Date().getTimezoneOffset() * 60;
    let tick = Math.ceil((t0 + tzOff) / (stepH * 3600)) * stepH * 3600 - tzOff;
    for (; tick < t1; tick += stepH * 3600) {
      const d = new Date(tick * 1000);
      const label = stepH < 24 ? (d.getHours() === 0 ? d.toLocaleDateString(undefined, { weekday: "short" }) : d.getHours() + ":00") : d.toLocaleDateString(undefined, { day: "numeric", month: "short" });
      svg("text", { x: X(tick), y: H - 6, "text-anchor": "middle" }, axis).textContent = label;
    }

    // break the line on gaps > 3x the typical spacing
    const gaps = pts.slice(1).map((p, i) => p.ts - pts[i].ts).sort((a, b) => a - b);
    const typical = gaps.length ? gaps[Math.floor(gaps.length / 2)] : 3600;
    const segs = [[]];
    pts.forEach((p, i) => {
      if (i && p.ts - pts[i - 1].ts > Math.max(3 * typical, 1800)) segs.push([]);
      segs[segs.length - 1].push(p);
    });
    const base = Y(yt.lo);
    segs.forEach((seg) => {
      if (!seg.length) return;
      const line = seg.map((p, i) => (i ? "L" : "M") + X(p.ts).toFixed(1) + "," + Y(p.v).toFixed(1)).join("");
      svg("path", { class: "area", d: line + `L${X(seg[seg.length - 1].ts).toFixed(1)},${base}L${X(seg[0].ts).toFixed(1)},${base}Z` }, s);
      svg("path", { class: "series", d: line }, s);
    });
    // end marker + direct label of the latest value
    const last = pts[pts.length - 1];
    svg("circle", { class: "dot", cx: X(last.ts), cy: Y(last.v), r: 4 }, s);
    svg("text", { class: "endlabel", x: X(last.ts) + 8, y: Y(last.v) + 4 }, s).textContent = fmt(last.v, metric.dec);

    // crosshair + tooltip
    const hair = svg("line", { class: "hair", y1: m.t, y2: H - m.b, visibility: "hidden" }, s);
    const hdot = svg("circle", { class: "dot", r: 4, visibility: "hidden" }, s);
    const hit = svg("rect", { x: m.l, y: 0, width: W - m.l - m.r, height: H, fill: "transparent", tabindex: 0 }, s);
    function at(clientX) {
      const r = s.getBoundingClientRect();
      const x = ((clientX - r.left) / r.width) * W;
      const ts = t0 + ((x - m.l) / (W - m.l - m.r)) * (t1 - t0);
      let lo = 0, hi = pts.length - 1;
      while (hi - lo > 1) { const mid = (lo + hi) >> 1; if (pts[mid].ts < ts) lo = mid; else hi = mid; }
      return Math.abs(pts[lo].ts - ts) < Math.abs(pts[hi].ts - ts) ? pts[lo] : pts[hi];
    }
    function show(p, cx, cy) {
      hair.setAttribute("x1", X(p.ts)); hair.setAttribute("x2", X(p.ts)); hair.setAttribute("visibility", "visible");
      hdot.setAttribute("cx", X(p.ts)); hdot.setAttribute("cy", Y(p.v)); hdot.setAttribute("visibility", "visible");
      const v = el("div", "v"); v.append(el("span", "key"), document.createTextNode(fmt(p.v, metric.dec) + " " + metric.unit));
      showTip(cx, cy, [v, el("div", "k", metric.title + " · " + fmtTime(p.ts, true))]);
    }
    const hide = () => { hair.setAttribute("visibility", "hidden"); hdot.setAttribute("visibility", "hidden"); hideTip(); };
    hit.addEventListener("pointermove", (e) => show(at(e.clientX), e.clientX, e.clientY));
    hit.addEventListener("pointerleave", hide);
    hit.addEventListener("focus", () => { const r = s.getBoundingClientRect(); show(last, r.right - 60, r.top + 20); });
    hit.addEventListener("blur", hide);
  }

  // ---------------------------------------------------------------- render
  function renderTiles(dev, fc) {
    const L = (dev && dev.latest) || {};
    const now = fc && fc.server && fc.server.now;
    const tiles = [
      ["Temperature", fmt(L.temperature, 1) + " °C"],
      ["Humidity", fmt(L.humidity, 0) + " %"],
      ["Pressure (sea level)", fmt(L.pressure_sea, 1) + " hPa", now && now.trend_3h != null ? (now.trend_3h > 0 ? "+" : "") + fmt(now.trend_3h, 1) + " hPa / 3 h, " + now.trend : null],
      ["Light", L.lux == null ? "–" : fmt(L.lux, 0) + " lx", now && now.sky !== "unknown" ? "Sky: " + now.sky.replace("_", " ") : null],
      ["Last update", L.ts ? ago(L.ts) : "–", dev && dev.status && dev.status.rssi != null ? "Wi-Fi " + dev.status.rssi + " dBm" : null],
    ];
    $("tiles").replaceChildren(...tiles.map(([k, v, d]) => {
      const t = el("div", "tile");
      t.append(el("div", "label", k), el("div", "value", v));
      if (d) t.append(el("div", "delta", d));
      return t;
    }));
  }

  function renderForecast() {
    const fc = state.fc;
    const f = fc && fc[state.src];
    const days = $("days"), now = $("nowcast"), note = $("fcnote");
    days.replaceChildren(); now.replaceChildren();
    if (!f) {
      note.textContent = state.src === "device" ? "The station has not sent a forecast yet." : (fc && fc.message) || "Not enough data for a forecast yet.";
      return;
    }
    if (f.now) {
      const txt = el("div");
      txt.append(el("div", null, "Next 12 hours: " + f.now.text), el("div", "muted small-text", "Pressure " + fmt(f.now.pressure, 1) + " hPa, " + f.now.trend));
      now.append(el("div", "big", ICON[f.now.condition] || ""), txt);
    }
    (f.days || []).forEach((d) => {
      const c = el("div", "day");
      const dt = d.date ? new Date(d.date + "T12:00:00") : null;
      c.append(el("div", "date", dt ? dt.toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short" }) : "Day +" + d.day));
      const ico = el("div", "ico", ICON[d.condition] || "?"); ico.setAttribute("aria-hidden", "true");
      c.append(ico, el("div", null, COND[d.condition] || d.condition));
      const t = el("div", "temps"); t.append(document.createTextNode(fmt(d.t_max, 0) + "° "), el("span", "lo", fmt(d.t_min, 0) + "°"));
      c.append(t, el("div", "meta", "Rain " + Math.round(d.rain_prob * 100) + "% · RH " + fmt(d.humidity, 0) + "%"), el("div", "meta", d.text));
      const m = el("div", "meter"); const i = el("i"); i.style.width = d.confidence + "%"; m.append(i);
      m.setAttribute("role", "meter"); m.setAttribute("aria-valuenow", d.confidence); m.setAttribute("aria-valuemin", 0); m.setAttribute("aria-valuemax", 100);
      m.title = "Confidence " + d.confidence + "%";
      c.append(m, el("div", "meta", "confidence " + d.confidence + "%"));
      days.append(c);
    });
    const when = f.generated_at || f.issued_at;
    const method = state.src === "server" ? "Method: " + (f.method || "physics").replace(/\+/g, " + ") + ". " : "Computed on the ESP from its own sensors. ";
    note.textContent = method + (when ? "Issued " + ago(when) + ". " : "") + (f.history_hours != null ? "Based on " + f.history_hours + " h of history. " : "") +
      "Local-sensor forecasts beyond 1–2 days are rough; confidence shows how much to trust each day.";
  }

  function renderCharts() {
    const host = $("charts");
    host.classList.remove("loading");
    host.replaceChildren();
    // append every cell first so each measures its final grid width
    const cells = METRICS.map(() => host.appendChild(el("div")));
    METRICS.forEach((m, i) => lineChart(cells[i], m, state.data.rows));
    renderTable();
  }

  function renderTable() {
    const wrap = $("tableWrap");
    wrap.hidden = !state.table;
    $("tableToggle").setAttribute("aria-pressed", String(state.table));
    $("tableToggle").textContent = state.table ? "Hide table" : "Table view";
    if (!state.table || !state.data) return;
    const tbl = el("table");
    const hr = el("tr"); ["Time", ...METRICS.map((m) => m.title + " (" + m.unit + ")")].forEach((h) => hr.append(el("th", null, h)));
    const thead = el("thead"); thead.append(hr); tbl.append(thead);
    const tb = el("tbody");
    state.data.rows.slice().reverse().forEach((r) => {
      const tr = el("tr");
      tr.append(el("td", null, fmtTime(r.ts, true)), ...METRICS.map((m) => el("td", null, fmt(r[m.key], m.dec))));
      tb.append(tr);
    });
    tbl.append(tb); wrap.replaceChildren(tbl);
  }

  // ---------------------------------------------------------------- data
  let devices = [];
  async function loadDevices() {
    devices = await getJSON("/api/devices");
    const sel = $("device");
    sel.replaceChildren(...devices.map((d) => { const o = el("option", null, d.id); o.value = d.id; return o; }));
    if (!devices.length) { $("subtitle").textContent = "No stations yet - waiting for the first upload."; return false; }
    if (!state.device || !devices.find((d) => d.id === state.device)) state.device = devices[0].id;
    sel.value = state.device;
    return true;
  }
  async function loadAll() {
    try {
      if (!(await loadDevices())) return;
      $("charts").classList.add("loading");
      const id = encodeURIComponent(state.device);
      const [data, fc] = await Promise.all([
        getJSON(`/api/devices/${id}/readings?hours=${state.hours}`),
        getJSON(`/api/devices/${id}/forecast`),
      ]);
      state.data = data; state.fc = fc;
      const dev = devices.find((d) => d.id === state.device);
      $("subtitle").textContent = "Station " + state.device + (dev ? " · last seen " + ago(dev.last_seen) : "");
      renderTiles(dev, fc); renderForecast(); renderCharts();
    } catch (e) {
      $("subtitle").textContent = "Error: " + e.message;
    }
  }

  // ---------------------------------------------------------------- events
  $("ranges").addEventListener("click", (e) => {
    const b = e.target.closest("button"); if (!b) return;
    state.hours = +b.dataset.h;
    [...$("ranges").children].forEach((x) => x.classList.toggle("on", x === b));
    loadAll();
  });
  $("fcsrc").addEventListener("click", (e) => {
    const b = e.target.closest("button"); if (!b) return;
    state.src = b.dataset.src;
    [...$("fcsrc").children].forEach((x) => x.classList.toggle("on", x === b));
    renderForecast();
  });
  $("device").addEventListener("change", (e) => { state.device = e.target.value; loadAll(); });
  $("tableToggle").addEventListener("click", () => { state.table = !state.table; renderTable(); });
  $("theme").addEventListener("click", () => {
    const root = document.documentElement;
    const dark = root.dataset.theme ? root.dataset.theme === "dark" : matchMedia("(prefers-color-scheme: dark)").matches;
    root.dataset.theme = dark ? "light" : "dark";
    localStorage.setItem("theme", root.dataset.theme);
  });
  const saved = localStorage.getItem("theme");
  if (saved) document.documentElement.dataset.theme = saved;
  let rt;
  window.addEventListener("resize", () => { clearTimeout(rt); rt = setTimeout(() => state.data && renderCharts(), 150); });

  loadAll();
  setInterval(loadAll, 5 * 60 * 1000);
})();
