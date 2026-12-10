// Weather station phone app. Three tabs:
//   Station  - live data + forecast straight from the ESP8266 (http://weather-esp.local/api/forecast)
//   Forecast - the server's blended forecast (local sensors + history + Open-Meteo)
//   History  - charts and statistics from the server
// Runs inside the Android WebView (requests go through the native bridge, which
// resolves .local names and is not limited by CORS) and also in a normal browser.
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const NS = "http://www.w3.org/2000/svg";
  const METRICS = [
    { key: "temperature", title: "Temperature", unit: "°C", dec: 1, color: "#ffb15c" },
    { key: "humidity", title: "Humidity", unit: "%", dec: 0, color: "#6fd3ff" },
    { key: "pressure_sea", title: "Pressure", unit: "hPa", dec: 1, color: "#c3a6ff" },
    { key: "lux", title: "Light", unit: "lx", dec: 0, color: "#ffe066" },
  ];
  const COND = { sunny: "Sunny", partly_cloudy: "Partly cloudy", cloudy: "Cloudy", showers: "Showers", rain: "Rain", storm: "Thunderstorm", fog: "Fog", snow: "Snow" };
  const SKY = { clear: "clear sky", partly_cloudy: "some clouds", overcast: "overcast", night: "dark", unknown: "" };
  const TITLES = { esp: "Station", server: "Forecast", history: "History" };

  // ================================================================ settings + cache
  const cfg = Object.assign({ esp: "weather-esp.local", server: "", serverRemote: "", device: "", useServer: true, alertFrost: true, frostBelow: 3, alertRain: true }, safeParse(localStorage.getItem("cfg")));
  // Alerts run natively (also in the background), so the app hands the settings to Android.
  function syncNative() {
    if (!(window.Native && Native.setConfig)) return;
    Native.setConfig(JSON.stringify({ esp: espBase(), servers: srvList(), device: cfg.device || (state.srv.dev && state.srv.dev.id) || "",
      useServer: !!cfg.useServer, frost: !!cfg.alertFrost, frostBelow: Number(cfg.frostBelow), rain: !!cfg.alertRain }));
  }
  function safeParse(s) { try { return JSON.parse(s) || {}; } catch (e) { return {}; } }
  const saveCfg = () => localStorage.setItem("cfg", JSON.stringify(cfg));
  function base(u) {
    u = (u || "").trim();
    if (!u) return "";
    if (!/^https?:\/\//i.test(u)) u = "http://" + u;
    return u.replace(/\/+$/, "");
  }
  const espBase = () => base(cfg.esp || "weather-esp.local");
  // Up to two server addresses: the home one and one that works away from home (public name, VPN ...).
  const srvList = () => [...new Set([base(cfg.server), base(cfg.serverRemote)].filter(Boolean))];
  let srvActive = "";
  const srvBase = () => (srvList().includes(srvActive) ? srvActive : srvList()[0] || "");
  const srvKey = () => srvList()[0] || "";
  const hostOf = (u) => u.replace(/^https?:\/\//i, "");
  const cache = {
    get(k) { const v = safeParse(localStorage.getItem("c:" + k)); return v.data ? v : null; },
    set(k, data) { try { localStorage.setItem("c:" + k, JSON.stringify({ at: Date.now() / 1000, data })); } catch (e) { /* full */ } },
  };

  // ================================================================ network
  const Native = window.Native;
  const pending = {};
  let seq = 0;
  window.__nativeResp = (id, status, body, err) => {
    const p = pending[id];
    delete pending[id];
    if (!p) return;
    if (err) return p.reject(new Error(err));
    if (status < 200 || status >= 300) return p.reject(new Error("HTTP " + status));
    try { p.resolve(JSON.parse(body)); } catch (e) { p.reject(new Error("unexpected answer (not JSON)")); }
  };
  function getJSON(url, timeout = 9000) {
    if (Native && Native.get) {
      return new Promise((resolve, reject) => {
        const id = ++seq;
        pending[id] = { resolve, reject };
        Native.get(id, url, timeout);
      });
    }
    const ac = new AbortController(), t = setTimeout(() => ac.abort(), timeout);
    return fetch(url, { signal: ac.signal })
      .then((r) => { if (!r.ok) throw new Error("HTTP " + r.status); return r.json(); })
      .catch((e) => { throw new Error(e.name === "AbortError" ? "timed out" : e.message); })
      .finally(() => clearTimeout(t));
  }

  // GET from the server: the address that worked last first, then the other one.
  async function srvGet(path, timeout = 15000) {
    const list = srvList();
    if (!list.length) throw new Error("no server set");
    const order = [srvBase(), ...list.filter((u) => u !== srvBase())];
    let err;
    for (const u of order) {
      try {
        const r = await getJSON(u + path, order.length > 1 && u === order[0] ? Math.min(timeout, 7000) : timeout);
        srvActive = u;
        return r;
      } catch (e) { err = e; }
    }
    throw err;
  }

  // ================================================================ helpers
  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function s(tag, attrs, parent) {
    const e = document.createElementNS(NS, tag);
    for (const k in attrs) e.setAttribute(k, attrs[k]);
    if (parent) parent.appendChild(e);
    return e;
  }
  const num = (v) => v != null && v !== "" && !isNaN(v);
  const fmt = (v, d = 0) => (num(v) ? Number(v).toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d, useGrouping: false }) : "–");
  const deg = (v) => (num(v) ? Math.round(v) + "°" : "–");
  const signed = (v, d = 1) => (v > 0 ? "+" : "") + fmt(v, d);
  const hourLabel = (ts) => new Date(ts * 1000).toLocaleTimeString(undefined, { hour: "numeric" });
  const clockLabel = (ts) => new Date(ts * 1000).toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
  const dayName = (date, i) => (i === 0 ? "Today" : i === 1 ? "Tomorrow" : date.toLocaleDateString(undefined, { weekday: "long" }));
  const weekday = (date) => date.toLocaleDateString(undefined, { weekday: "long" });
  const parseDate = (iso) => new Date(iso + "T12:00:00");
  const plusDays = (n) => { const d = new Date(); d.setHours(12, 0, 0, 0); d.setDate(d.getDate() + n); return d; };
  function ago(ts) {
    const sec = Date.now() / 1000 - ts;
    if (sec < 90) return "just now";
    if (sec < 3600) return Math.round(sec / 60) + " min ago";
    if (sec < 86400) return Math.round(sec / 3600) + " h ago";
    return Math.round(sec / 86400) + " d ago";
  }
  function dewPoint(t, rh) {
    if (!num(t) || !num(rh) || rh <= 0) return null;
    const a = 17.62, b = 243.12, g = Math.log(rh / 100) + (a * t) / (b + t);
    return (b * g) / (a - g);
  }
  // Australian apparent temperature (Steadman) for still air
  function feelsLike(t, rh) {
    if (!num(t) || !num(rh)) return t;
    const e = (rh / 100) * 6.105 * Math.exp((17.27 * t) / (237.7 + t));
    return t + 0.33 * e - 4.0;
  }
  function compass(d) {
    if (!num(d)) return "";
    return ["N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"][Math.round(d / 22.5) % 16];
  }
  const TSTOPS = [[-10, [106, 140, 255]], [0, [79, 179, 255]], [10, [126, 224, 195]], [18, [255, 209, 102]], [26, [255, 140, 66]], [34, [255, 77, 77]]];
  function tempColor(t) {
    if (!num(t)) return "#fff";
    if (t <= TSTOPS[0][0]) return `rgb(${TSTOPS[0][1]})`;
    for (let i = 1; i < TSTOPS.length; i++) {
      const [t1, c1] = TSTOPS[i], [t0, c0] = TSTOPS[i - 1];
      if (t <= t1) {
        const f = (t - t0) / (t1 - t0);
        return `rgb(${c0.map((c, j) => Math.round(c + (c1[j] - c) * f))})`;
      }
    }
    return `rgb(${TSTOPS[TSTOPS.length - 1][1]})`;
  }
  // monotone cubic interpolation (no overshoot between points)
  function smooth(pts) {
    const n = pts.length;
    if (n < 2) return n ? `M${pts[0].x},${pts[0].y}` : "";
    const dx = [], m = [], t = [];
    for (let i = 0; i < n - 1; i++) { dx[i] = pts[i + 1].x - pts[i].x || 1e-6; m[i] = (pts[i + 1].y - pts[i].y) / dx[i]; }
    t[0] = m[0]; t[n - 1] = m[n - 2];
    for (let i = 1; i < n - 1; i++) t[i] = m[i - 1] * m[i] <= 0 ? 0 : (m[i - 1] + m[i]) / 2;
    for (let i = 0; i < n - 1; i++) {
      if (m[i] === 0) { t[i] = t[i + 1] = 0; continue; }
      const a = t[i] / m[i], b = t[i + 1] / m[i], q = a * a + b * b;
      if (q > 9) { const k = 3 / Math.sqrt(q); t[i] = k * a * m[i]; t[i + 1] = k * b * m[i]; }
    }
    let d = `M${pts[0].x.toFixed(1)},${pts[0].y.toFixed(1)}`;
    for (let i = 0; i < n - 1; i++) {
      const p = pts[i], q = pts[i + 1], h = dx[i] / 3;
      d += `C${(p.x + h).toFixed(1)},${(p.y + t[i] * h).toFixed(1)} ${(q.x - h).toFixed(1)},${(q.y - t[i + 1] * h).toFixed(1)} ${q.x.toFixed(1)},${q.y.toFixed(1)}`;
    }
    return d;
  }
  function niceTicks(min, max, count) {
    if (min === max) { min -= 1; max += 1; }
    const step0 = (max - min) / count, mag = Math.pow(10, Math.floor(Math.log10(step0))), nrm = step0 / mag;
    const step = (nrm >= 5 ? 10 : nrm >= 2 ? 5 : nrm >= 1 ? 2 : 1) * mag;
    const lo = Math.floor(min / step) * step, hi = Math.ceil(max / step) * step, ticks = [];
    for (let v = lo; v <= hi + step / 2; v += step) ticks.push(+v.toFixed(10));
    return { lo, hi, ticks };
  }
  const compact = (v) => (Math.abs(v) >= 10000 ? Math.round(v / 1000) + "K" : v.toLocaleString(undefined, { maximumFractionDigits: 1 }));

  // ================================================================ icons (static markup, no user data)
  const CLOUD = (fill, tx = 0, ty = 0, sc = 1) =>
    `<g class="float" transform="translate(${tx} ${ty}) scale(${sc})" fill="${fill}">
       <circle cx="22" cy="38" r="10"/><circle cx="34" cy="30" r="14"/><circle cx="46" cy="38" r="10"/>
       <rect x="12" y="34" width="44" height="14" rx="7"/></g>`;
  const SUN = (cx, cy, r) =>
    `<g><g class="rays" stroke="#FFD34E" stroke-width="3" stroke-linecap="round">${[0, 45, 90, 135, 180, 225, 270, 315]
      .map((a) => { const c = Math.cos((a * Math.PI) / 180), sn = Math.sin((a * Math.PI) / 180);
        return `<line x1="${(cx + c * (r + 4)).toFixed(1)}" y1="${(cy + sn * (r + 4)).toFixed(1)}" x2="${(cx + c * (r + 9)).toFixed(1)}" y2="${(cy + sn * (r + 9)).toFixed(1)}"/>`; }).join("")}</g>
     <circle cx="${cx}" cy="${cy}" r="${r}" fill="url(#sunG)"/></g>`;
  let maskN = 0;
  const MOON = (cx, cy, r) => {
    const id = "mm" + ++maskN;
    return `<g><mask id="${id}"><rect width="64" height="64" fill="#fff"/><circle cx="${cx + r * 0.55}" cy="${cy - r * 0.35}" r="${r}" fill="#000"/></mask>
     <circle cx="${cx}" cy="${cy}" r="${r}" fill="#F4F0CF" mask="url(#${id})"/></g>`;
  };
  const DROPS = (color) =>
    `<g stroke="${color}" stroke-width="3" stroke-linecap="round"><line class="drop" x1="24" y1="52" x2="22" y2="58"/>
     <line class="drop d2" x1="34" y1="52" x2="32" y2="58"/><line class="drop d3" x1="44" y1="52" x2="42" y2="58"/></g>`;
  const DEFS = `<defs><radialGradient id="sunG" cx="40%" cy="40%"><stop offset="0" stop-color="#FFF3B0"/><stop offset=".6" stop-color="#FFD34E"/><stop offset="1" stop-color="#FFA92E"/></radialGradient></defs>`;
  function icon(kind, isDay = true, size = 64) {
    let body;
    const day = isDay !== false;
    switch (kind) {
      case "sunny": body = day ? SUN(32, 32, 13) : MOON(32, 32, 15); break;
      case "partly_cloudy": body = (day ? SUN(24, 24, 10) : MOON(24, 22, 11)) + CLOUD("#F7FAFF", 6, 8, 0.86); break;
      case "cloudy": body = CLOUD("#C9D5E3", -6, -6, 0.75) + CLOUD("#F7FAFF", 4, 4, 0.9); break;
      case "showers": body = (day ? SUN(22, 20, 9) : MOON(22, 18, 10)) + CLOUD("#E6EDF6", 6, 2, 0.86) + DROPS("#7CC6FF"); break;
      case "rain": body = CLOUD("#AEBBCB", -4, -4, 0.75) + CLOUD("#DCE4EE", 4, 0, 0.9) + DROPS("#5AB4FF"); break;
      case "storm": body = CLOUD("#7E8A9C", -4, -4, 0.75) + CLOUD("#B3BECC", 4, 0, 0.9) +
        `<polygon class="bolt" points="34,44 26,56 33,56 29,64 42,50 35,50 39,44" fill="#FFD34E"/>`; break;
      case "snow": body = CLOUD("#E6EDF6", 4, 0, 0.9) +
        `<g fill="#fff" class="flake"><circle cx="24" cy="54" r="2.6"/><circle cx="34" cy="58" r="2.6"/><circle cx="44" cy="54" r="2.6"/></g>`; break;
      case "fog": body = CLOUD("#DCE4EE", 4, -4, 0.85) +
        `<g stroke="#E8EEF5" stroke-width="3" stroke-linecap="round" class="fogline"><line x1="14" y1="50" x2="50" y2="50"/><line x1="20" y1="57" x2="56" y2="57"/></g>`; break;
      default: body = CLOUD("#F7FAFF", 4, 4, 0.9);
    }
    return `<svg class="wx" viewBox="0 0 64 64" width="${size}" height="${size}" aria-hidden="true">${DEFS}${body}</svg>`;
  }

  // ================================================================ sky scene
  function initSky() {
    const stars = $("stars");
    for (let i = 0; i < 70; i++) {
      const st = el("span");
      st.style.left = Math.random() * 100 + "%";
      st.style.top = Math.random() * 70 + "%";
      st.style.animationDelay = Math.random() * 4 + "s";
      st.style.opacity = 0.3 + Math.random() * 0.7;
      stars.append(st);
    }
    const clouds = $("clouds");
    for (let i = 0; i < 6; i++) {
      const c = el("span");
      const w = 220 + Math.random() * 300;
      c.style.width = w + "px";
      c.style.height = w * 0.42 + "px";
      c.style.top = Math.random() * 60 + "%";
      c.style.animationDuration = 80 + Math.random() * 100 + "s";
      c.style.animationDelay = -Math.random() * 180 + "s";
      clouds.append(c);
    }
  }
  const scenes = {};
  function sceneFor(kind, isDay) {
    const map = { sunny: "clear", partly_cloudy: isDay ? "clear" : "cloudy", cloudy: "cloudy", showers: "rain", rain: "rain", storm: "storm", fog: "fog", snow: "snow" };
    let sc = map[kind] || "cloudy";
    if (sc !== "storm" && sc !== "fog") sc += isDay ? "-day" : "-night";
    return sc;
  }
  function applyScene() {
    const sc = scenes[state.tab] || scenes.server || scenes.esp || "cloudy-day";
    document.body.className = "scene-" + sc;
  }

  // ================================================================ tooltip
  const tip = $("tip");
  function showTip(x, y, rows) {
    tip.replaceChildren(...rows);
    tip.hidden = false;
    const w = tip.offsetWidth, h = tip.offsetHeight;
    let left = x - w / 2, top = y - h - 18;
    left = Math.max(8, Math.min(innerWidth - w - 8, left));
    if (top < 60) top = y + 22;
    tip.style.left = left + "px";
    tip.style.top = top + "px";
  }
  const hideTip = () => (tip.hidden = true);
  function tipRow(color, text) {
    const v = el("div", "v");
    if (color) { const k = el("span", "key"); k.style.background = color; v.append(k); }
    v.append(document.createTextNode(text));
    return v;
  }

  // ================================================================ shared bits
  function setTemp(host, t) {
    host.replaceChildren();
    if (num(t)) {
      host.append(document.createTextNode(Math.round(t)));
      const sup = document.createElement("sup"); sup.textContent = "°C"; host.append(sup);
    } else host.textContent = "–";
  }
  function card(label, value, unit, sub) {
    const c = el("div", "metric");
    c.append(el("div", "label", label));
    const v = el("div", "value", value);
    if (unit) v.append(el("small", null, unit));
    c.append(v);
    if (sub) c.append(el("div", "sub", sub));
    return c;
  }
  function viz(markup, w, h, mode) {
    const d = el("div", "viz" + (mode ? " " + mode : ""));
    d.innerHTML = `<svg width="${w}" height="${h}" viewBox="0 0 ${w} ${h}" aria-hidden="true">${markup}</svg>`;
    return d;
  }
  function sparkline(rows, key, color) {
    const pts = (rows || []).filter((r) => num(r[key]));
    if (pts.length < 2) return null;
    const W = 200, H = 36, vs = pts.map((p) => p[key]), lo = Math.min(...vs), hi = Math.max(...vs), r = hi - lo || 1;
    const t0 = pts[0].ts, t1 = pts[pts.length - 1].ts || t0 + 1;
    const xy = pts.map((p) => ({ x: ((p.ts - t0) / (t1 - t0)) * W, y: 4 + (1 - (p[key] - lo) / r) * (H - 8) }));
    const svg = s("svg", { class: "spark", viewBox: `0 0 ${W} ${H}`, preserveAspectRatio: "none", "aria-hidden": "true" });
    s("path", { d: smooth(xy), fill: "none", stroke: color, "stroke-width": 2, "vector-effect": "non-scaling-stroke" }, svg);
    return svg;
  }
  function humidityCard(t, rh) {
    const dp = dewPoint(t, rh);
    const hc = card("Humidity", fmt(rh), "%", dp != null ? `Dew point ${deg(dp)}` : null);
    if (num(rh)) {
      const C = 2 * Math.PI * 20, f = Math.max(0, Math.min(1, rh / 100));
      hc.append(viz(`<circle cx="25" cy="25" r="20" fill="none" stroke="rgba(255,255,255,.14)" stroke-width="6"/>
        <circle cx="25" cy="25" r="20" fill="none" stroke="#6fd3ff" stroke-width="6" stroke-linecap="round"
          stroke-dasharray="${(C * f).toFixed(1)} ${C.toFixed(1)}" transform="rotate(-90 25 25)"/>`, 50, 50));
    }
    return hc;
  }
  function pressureCard(p, tr, spark) {
    const arrow = !num(tr) ? "" : tr >= 0.5 ? "↗ " : tr <= -0.5 ? "↘ " : "→ ";
    const pc = card("Pressure", fmt(p), "hPa", num(tr) ? `${arrow}${signed(tr)} hPa in 3 h` : "Trend after 3 h of data");
    const sp = sparkline(spark, "pressure_sea", "#c3a6ff");
    if (sp) pc.insertBefore(sp, pc.lastChild);
    return pc;
  }
  function lightCard(lux, sky) {
    const lc = card("Light", compact(lux), "lx", sky && SKY[sky] ? "Sky: " + SKY[sky] : "BH1750 sensor");
    const bar = el("div", "lightbar"), i = el("i");
    i.style.width = Math.min(100, (Math.log10(1 + Math.max(0, lux)) / Math.log10(100001)) * 100) + "%";
    bar.append(i);
    lc.insertBefore(bar, lc.lastChild);
    return lc;
  }
  function banner(id, kind, title, text, action) {
    const b = $(id);
    if (!title) { b.hidden = true; return; }
    b.className = "banner" + (kind === "info" ? " info" : "");
    b.replaceChildren();
    const d = el("div");
    d.append(el("b", null, title), document.createTextNode(text || ""));
    if (action) {
      const btn = el("button", "btn small ghost", action[0]);
      btn.type = "button";
      btn.addEventListener("click", action[1]);
      d.append(el("br"), btn);
    }
    b.append(d);
    b.hidden = false;
  }

  // daily rows, used by both forecast tabs
  function renderDays(host, rows, opts) {
    host.replaceChildren();
    const all = rows.flatMap((d) => [d.t_min, d.t_max]).filter(num);
    if (!all.length) { host.append(el("div", "note", "No forecast yet.")); return; }
    const lo = Math.floor(Math.min(...all)), hi = Math.ceil(Math.max(...all)), span = hi - lo || 1;
    rows.forEach((d) => {
      const date = d.date ? parseDate(d.date) : plusDays(d.day);
      const key = opts.key + d.day;
      const row = el("div", "drow" + (state.open.has(key) ? " open" : ""));
      const head = el("button", "dhead");
      head.type = "button";
      head.setAttribute("aria-expanded", String(row.classList.contains("open")));
      const name = el("div", "dname", dayName(date, d.day));
      name.append(el("small", null, date.toLocaleDateString(undefined, { day: "numeric", month: "short" })));
      const ic = el("div", "dicon"); ic.innerHTML = icon(d.icon || d.condition || "cloudy", true, 40);
      const rp = num(d.rain_prob) ? Math.round(d.rain_prob * 100) : null;
      const rain = el("div", "drain", rp != null && rp >= 10 ? "💧" + rp + "%" : "");
      const tmin = el("div", "dmin", deg(d.t_min)), tmax = el("div", "dmax", deg(d.t_max));
      const trackBox = el("div");
      const track = el("div", "track"), range = el("div", "range");
      const l = ((d.t_min - lo) / span) * 100, w = Math.max(4, ((d.t_max - d.t_min) / span) * 100);
      range.style.left = l + "%";
      range.style.width = w + "%";
      range.style.background = `linear-gradient(90deg, ${tempColor(d.t_min)}, ${tempColor(d.t_max)})`;
      track.append(range);
      if (d.today && num(opts.now)) { const nd = el("div", "now"); nd.style.left = Math.max(0, Math.min(100, ((opts.now - lo) / span) * 100)) + "%"; track.append(nd); }
      trackBox.append(track);
      if (num(d.confidence) && !d.today) {
        const cf = el("div", "dconf");
        for (let i = 0; i < 5; i++) cf.append(el("i", i < Math.round(d.confidence / 20) ? "on" : ""));
        trackBox.append(cf);
      }
      const chev = el("div", "chev");
      chev.innerHTML = `<svg width="14" height="14" viewBox="0 0 14 14"><path d="M3 5l4 4 4-4" stroke="#fff" stroke-width="1.8" fill="none" stroke-linecap="round"/></svg>`;
      head.append(name, ic, rain, tmin, trackBox, tmax, chev);

      const det = el("div", "ddetail"), inner = el("div");
      if (d.text) inner.append(el("div", "dtext", d.text));
      const grid = el("div", "dgrid");
      const kv = (k, v) => { if (v == null || v === "") return; const c = el("div"); c.append(el("div", "k", k), el("div", "v", v)); grid.append(c); };
      kv("Rain chance", rp != null ? rp + "%" : null);
      kv("Precipitation", num(d.precip_mm) ? fmt(d.precip_mm, 1) + " mm" : null);
      kv("Humidity", num(d.humidity) ? fmt(d.humidity) + "%" : null);
      kv("Pressure", num(d.pressure) ? fmt(d.pressure, 1) + " hPa" : null);
      kv("Wind", num(d.wind_max) ? `${fmt(d.wind_max)} km/h ${compass(d.wind_dir)}` : null);
      kv("UV index", num(d.uv) ? fmt(d.uv, 0) : null);
      kv("Sunrise", d.sunrise ? clockLabel(d.sunrise) : null);
      kv("Sunset", d.sunset ? clockLabel(d.sunset) : null);
      kv("Confidence", num(d.confidence) ? d.confidence + "%" : null);
      inner.append(grid);
      if (d.sources) {
        const src = el("div", "sources"), S = d.sources;
        if (S.local) src.append(el("span", null, `Local sensors ${deg(S.local.t_min)} / ${deg(S.local.t_max)}`));
        if (S.analog) src.append(el("span", null, `Similar past days (${S.analog.n}) ${deg(S.analog.t_min)} / ${deg(S.analog.t_max)}`));
        if (S["open-meteo"]) src.append(el("span", null, `Open-Meteo ${deg(S["open-meteo"].t_min)} / ${deg(S["open-meteo"].t_max)}`));
        if (num(d.model_weight)) src.append(el("span", null, `Model weight ${Math.round(d.model_weight * 100)}%`));
        inner.append(src);
      }
      det.append(inner);
      head.addEventListener("click", () => {
        const open = row.classList.toggle("open");
        head.setAttribute("aria-expanded", String(open));
        open ? state.open.add(key) : state.open.delete(key);
      });
      row.append(head, det);
      host.append(row);
    });
  }

  // ================================================================ state
  const state = {
    tab: localStorage.getItem("tab") || "esp",
    open: new Set(),
    esp: { data: null, at: 0, err: null, busy: false },
    srv: { devices: [], dev: null, fc: null, spark: null, at: 0, err: null, busy: false },
    hist: { hours: 72, data: null, err: null, busy: false, key: "" },
    table: false,
  };

  // ================================================================ ESP tab
  function espKind(j) {
    const n = j.now || {};
    if (["rain", "storm", "showers"].includes(n.condition) && n.sky !== "clear") return n.condition;
    if (n.sky === "clear") return "sunny";
    if (n.sky === "overcast") return "cloudy";
    if (n.sky === "partly_cloudy") return "partly_cloudy";
    return n.condition || "cloudy";
  }
  function espIsDay(j) {
    const c = j.current || {}, n = j.now || {};
    if (n.sky === "night") return false;
    if (num(c.lux) && c.lux >= 0) return c.lux >= 10;
    const h = new Date().getHours();
    return h >= 7 && h < 19;
  }
  function espSummary(j) {
    const n = j.now || {}, c = j.current || {}, parts = [];
    if (n.text) parts.push(n.text + ".");
    if (num(n.trend_3h) && Math.abs(n.trend_3h) >= 0.5) parts.push(`Pressure ${n.trend_3h > 0 ? "rising" : "falling"} (${signed(n.trend_3h)} hPa in 3 h).`);
    const days = j.days || [];
    const wet = days.find((d) => d.rain_prob >= 0.5);
    if (wet) parts.push(`Rain likely ${wet.day === 1 ? "tomorrow" : "on " + weekday(plusDays(wet.day))} (${Math.round(wet.rain_prob * 100)}%).`);
    else if (days.length) parts.push(`No significant rain expected over the next ${days.length} days.`);
    if (days.length >= 2 && num(c.temperature)) {
      const last = days[days.length - 1];
      if (num(last.t_max) && days[0] && num(days[0].t_max) && Math.abs(last.t_max - days[0].t_max) >= 3)
        parts.push(`${last.t_max > days[0].t_max ? "Warming" : "Cooling"} to ${deg(last.t_max)} by ${weekday(plusDays(last.day))}.`);
    }
    return parts.join(" ");
  }
  function gauge(p, tr) {
    // classic barometer dial: 950 ... 1050 hPa over a 240° sweep
    const cx = 75, cy = 72, R = 58, A = (v) => ((210 - ((Math.max(950, Math.min(1050, v)) - 950) / 100) * 240) * Math.PI) / 180;
    const pt = (v, r) => [cx + r * Math.cos(A(v)), cy - r * Math.sin(A(v))];
    const arc = (a, b, color) => {
      const [x1, y1] = pt(a, R), [x2, y2] = pt(b, R), large = (b - a) / 100 * 240 > 180 ? 1 : 0;
      return `<path d="M${x1.toFixed(1)} ${y1.toFixed(1)} A${R} ${R} 0 ${large} 1 ${x2.toFixed(1)} ${y2.toFixed(1)}" stroke="${color}" stroke-width="9" fill="none" stroke-linecap="butt"/>`;
    };
    let m = arc(950, 975, "#8d7bff") + arc(975, 995, "#5ab4ff") + arc(995, 1010, "#a9b8cc") + arc(1010, 1030, "#ffd34e") + arc(1030, 1050, "#ff9a4d");
    for (let v = 950; v <= 1050; v += 10) {
      const [a, b] = pt(v, R - 9), [c, d] = pt(v, R - (v % 50 === 0 ? 17 : 13));
      m += `<line x1="${a.toFixed(1)}" y1="${b.toFixed(1)}" x2="${c.toFixed(1)}" y2="${d.toFixed(1)}" stroke="rgba(255,255,255,.55)" stroke-width="1.4"/>`;
    }
    [[965, "Stormy"], [985, "Rain"], [1002, "Change"], [1020, "Fair"], [1040, "Dry"]].forEach(([v, t]) => {
      const [x, y] = pt(v, R + 11);
      m += `<text x="${x.toFixed(1)}" y="${(y + 3).toFixed(1)}" text-anchor="middle">${t}</text>`;
    });
    if (num(p)) {
      const [nx, ny] = pt(p, R - 14);
      m += `<line x1="${cx}" y1="${cy}" x2="${nx.toFixed(1)}" y2="${ny.toFixed(1)}" stroke="#fff" stroke-width="3" stroke-linecap="round"/>`;
      if (num(tr) && Math.abs(tr) >= 0.3) {
        const [gx, gy] = pt(p + tr * 4, R - 3);
        m += `<circle cx="${gx.toFixed(1)}" cy="${gy.toFixed(1)}" r="3" fill="#fff" opacity=".55"/>`;
      }
    }
    m += `<circle cx="${cx}" cy="${cy}" r="6" fill="#fff"/><circle cx="${cx}" cy="${cy}" r="2.5" fill="#1b3f73"/>`;
    m += `<text x="${cx}" y="${cy + 26}" text-anchor="middle" style="fill:#fff;font-size:17px;font-weight:600">${num(p) ? Math.round(p) : "–"}</text>`;
    m += `<text x="${cx}" y="${cy + 37}" text-anchor="middle">hPa</text>`;
    return `<svg viewBox="-14 -8 178 128" aria-hidden="true">${m}</svg>`;
  }
  function renderEsp() {
    const st = state.esp, j = st.data;
    const host = hostOf(espBase());
    const via = j && j.via_server;
    sourceRow();
    if (st.err && !(srvList().length && (cfg.useServer || via))) {
      banner("esp-banner", "err", `Can’t reach the station (${host})`,
        `${st.err}. Check that the phone is on the same Wi-Fi as the station.${j ? " Showing the last data, from " + ago(st.at) + "." : srvList().length ? "" : " Away from home? Add your server in Settings to see the station through it."}`,
        ["Settings", openSettings]);
    } else if (st.err && cfg.useServer) {
      banner("esp-banner", "err", "Can’t reach the station or the server", `${st.err}.${j ? " Showing the last data, from " + ago(st.at) + "." : ""}`, ["Settings", openSettings]);
    } else banner("esp-banner");
    if (!j) {
      $("esp-place").textContent = host;
      $("esp-cond").textContent = st.busy ? "Connecting to the station…" : "No data yet";
      return;
    }
    const c = j.current || {}, n = j.now || {}, days = j.days || [];
    const kind = espKind(j), day = espIsDay(j);
    scenes.esp = sceneFor(kind, day);
    $("esp-place").textContent = (j.device_id ? j.device_id + " · " : "") + (via ? "via server" : host);
    setTemp($("esp-temp"), c.temperature);
    $("esp-cond").textContent = n.condition ? COND[kind] || "" : "Collecting data…";
    const fl = feelsLike(c.temperature, c.humidity), dp = dewPoint(c.temperature, c.humidity);
    $("esp-hilo").textContent = [num(fl) ? "Feels like " + deg(fl) : null, dp != null ? "Dew point " + deg(dp) : null].filter(Boolean).join("  ·  ") || " ";
    $("esp-icon").innerHTML = icon(kind, day, 160);
    $("esp-summary").textContent = espSummary(j);

    // cards
    const cards = [];
    cards.push(humidityCard(c.temperature, c.humidity));
    cards.push(pressureCard(num(c.pressure_sea) ? c.pressure_sea : n.pressure, n.trend_3h, null));
    if (num(c.lux) && c.lux >= 0) cards.push(lightCard(c.lux, n.sky));
    cards.push(card("Feels like", deg(fl), null, num(c.temperature) ? `Measured ${fmt(c.temperature, 1)} °C` : null));
    const d1 = days[0];
    if (d1 && num(d1.rain_prob)) {
      const rc = card("Rain tomorrow", fmt(d1.rain_prob * 100), "%", d1.text || "");
      const f = Math.max(0, Math.min(1, d1.rain_prob));
      rc.append(viz(`<path d="M18 4 C18 4 6 18 6 26 a12 12 0 0 0 24 0 C30 18 18 4 18 4Z" fill="rgba(255,255,255,.14)"/>
        <clipPath id="dropc"><rect x="0" y="${(40 - 36 * f).toFixed(1)}" width="36" height="40"/></clipPath>
        <path d="M18 4 C18 4 6 18 6 26 a12 12 0 0 0 24 0 C30 18 18 4 18 4Z" fill="#7cc6ff" clip-path="url(#dropc)"/>`, 36, 40));
      cards.push(rc);
    }
    const staleVia = via && j.measured_at && Date.now() / 1000 - j.measured_at > 30 * 60;
    const hs = card("Station", st.err ? "Offline" : via ? (staleVia ? "Not uploading" : "Via server") : "Online", null,
      [via && j.measured_at ? "measured " + ago(j.measured_at) : null, j.history_hours != null ? j.history_hours + " h of history" : null,
        j.time_valid === false ? "clock not synced" : null].filter(Boolean).join(" · "));
    hs.querySelector(".value").classList.add("sm");
    hs.append(viz(`<circle cx="9" cy="9" r="6" fill="${st.err || staleVia ? "#ff6b6b" : via ? "#ffc857" : "#5ee39b"}"/>`, 18, 18));
    cards.push(hs);
    $("esp-metrics").replaceChildren(...cards);

    // outlook
    const o = $("esp-outlook");
    o.replaceChildren();
    const g = el("div", "gauge"); g.innerHTML = gauge(num(c.pressure_sea) ? c.pressure_sea : n.pressure, n.trend_3h);
    const t = el("div");
    if (n.text) {
      t.append(el("div", "otext", n.text));
      const trend = n.trend ? n.trend[0].toUpperCase() + n.trend.slice(1) : "";
      t.append(el("div", "osub", `${trend ? "Pressure " + trend.toLowerCase() : ""}${num(n.trend_3h) ? ` (${signed(n.trend_3h)} hPa in 3 h)` : ""}. Zambretti forecaster using pressure, its trend, the season and your altitude.`));
      $("esp-letter").textContent = n.zambretti ? "Zambretti " + n.zambretti : "";
    } else {
      t.append(el("div", "otext", "Collecting data"));
      t.append(el("div", "osub", `The station needs a few hours of pressure readings before it can forecast (${j.history_hours || 0} h so far).`));
      $("esp-letter").textContent = "";
    }
    o.append(g, t);

    // days
    $("esp-dtitle").textContent = days.length ? `${days.length}-day forecast` : "Forecast";
    renderDays($("esp-daily"), days, { key: "esp" });
    $("esp-note").textContent = `Computed on the ESP8266 from its own sensors${via ? " (the copy it uploaded to the server)" : ""}. ${j.generated_at && j.time_valid !== false ? "Updated " + ago(j.generated_at) + ". " : ""}Accuracy drops after the first day or two — the dots show confidence. Tap a day for details.`;
  }
  async function loadEsp(force) {
    const st = state.esp;
    if (st.busy) return;
    st.busy = true;
    if (!st.data) {
      const c = cache.get("esp:" + espBase());
      if (c) { st.data = c.data; st.at = c.at; }
    }
    busyUI();
    const fallback = cfg.useServer && srvList().length > 0;
    // Away from home: ask the server at the same time as the station, so the tab doesn't wait for the station's timeout.
    const early = fallback && (st.data && st.data.via_server || st.espErr) ? stationFromServer().catch((e) => e) : null;
    const got = (data) => {
      st.data = data;
      st.at = Date.now() / 1000;
      st.err = null;
      cache.set("esp:" + espBase(), data);
      if (Native && Native.evaluate) Native.evaluate(JSON.stringify(data)); // alerts right away while the app is open
    };
    try {
      got(await getJSON(espBase() + "/api/forecast", fallback ? 6000 : 9000));
      st.espErr = null;
    } catch (e) {
      st.espErr = e.message || "no answer";
      if (fallback) {
        try {
          const d = early ? await early : await stationFromServer();
          if (d instanceof Error) throw d;
          got(d);
        } catch (e2) {
          st.err = `station: ${st.espErr}; server: ${e2.message || "no answer"}`;
        }
      } else st.err = st.espErr;
    }
    st.busy = false;
    busyUI();
    renderEsp();
    if (state.tab === "esp") { applyScene(); header(); }
  }

  // The station's data as the server keeps it (latest reading + the forecast the ESP uploaded),
  // in the same shape as the ESP's own /api/forecast answer.
  async function stationFromServer() {
    let dev = state.srv.dev;
    const list = await srvGet("/api/devices", 12000);
    state.srv.devices = list;
    dev = list.find((d) => d.id === cfg.device) || list[0];
    if (!dev) throw new Error("the server has no station yet");
    state.srv.dev = dev;
    const fc = await srvGet(`/api/devices/${encodeURIComponent(dev.id)}/forecast`, 15000);
    const L = dev.latest || {}, dfc = fc.device || {}, sfc = fc.server || {};
    const now = dfc.now || (sfc.now ? { ...sfc.now, model: undefined } : {});
    return {
      device_id: dev.id, via_server: true, time_valid: true, measured_at: L.ts || dev.last_seen,
      current: { temperature: L.temperature, humidity: L.humidity, pressure: L.pressure, pressure_sea: L.pressure_sea, lux: num(L.lux) ? L.lux : -1 },
      generated_at: dfc.generated_at || dfc.issued_at || sfc.generated_at, history_hours: dfc.history_hours != null ? dfc.history_hours : sfc.history_hours,
      now, days: dfc.days || [], fw: dev.status && dev.status.fw,
    };
  }
  function sourceRow() {
    const st = state.esp, j = st.data, via = j && j.via_server, row = $("esp-source");
    const show = srvList().length > 0 && (st.espErr || via || (st.err && !cfg.useServer));
    row.hidden = !show;
    if (!show) return;
    $("esp-use-server").checked = !!cfg.useServer;
    if (via && cfg.useServer) {
      $("esp-src-title").textContent = "Station not reachable — using the server";
      $("esp-src-text").textContent = `Same readings, as the station uploaded them${j.measured_at ? ` (measured ${ago(j.measured_at)})` : ""}. Alerts use them too.`;
    } else {
      $("esp-src-title").textContent = "Station not reachable";
      $("esp-src-text").textContent = "Turn on to see its latest readings from the server.";
    }
  }

  // ================================================================ server tab
  function isDayNow(f) {
    const m = f && f.now && f.now.model;
    if (m && m.is_day != null) return m.is_day;
    const t = f && f.today, now = Date.now() / 1000;
    if (t && t.sunrise && t.sunset) return now >= t.sunrise && now < t.sunset;
    const h = new Date().getHours();
    return h >= 6 && h < 19;
  }
  function currentKind(f) {
    const m = f && f.now && f.now.model;
    if (m && m.icon) return m.icon;
    const sky = f && f.now && f.now.sky;
    if (sky === "clear") return "sunny";
    if (sky === "overcast") return "cloudy";
    return (f && f.now && f.now.condition) || "cloudy";
  }
  function srvSummary(f) {
    const parts = [];
    if (f.now && f.now.text) parts.push(f.now.text + ".");
    const tr = f.now && f.now.trend_3h;
    if (num(tr) && Math.abs(tr) >= 0.5) parts.push(`Pressure ${tr > 0 ? "rising" : "falling"} (${signed(tr)} hPa in 3 h).`);
    const hr = (f.hourly || []).find((h) => h.rain_prob >= 0.5);
    if (hr && f.hourly_source === "open-meteo") {
      const sameDay = new Date(hr.ts * 1000).toDateString() === new Date().toDateString();
      parts.push(`Rain likely ${sameDay ? "from" : "tomorrow from"} ${clockLabel(hr.ts)} (${Math.round(hr.rain_prob * 100)}%).`);
    } else {
      const dr = (f.days || []).find((d) => d.rain_prob >= 0.5);
      if (dr) parts.push(`Rain likely ${dr.day === 1 ? "tomorrow" : "on " + weekday(parseDate(dr.date))} (${Math.round(dr.rain_prob * 100)}%).`);
      else if (f.days && f.days.length) parts.push(`No significant rain expected over the next ${f.days.length} days.`);
    }
    const days = f.days || [];
    if (days.length >= 3 && f.today && num(f.today.t_max)) {
      const last = days[days.length - 1], diff = last.t_max - f.today.t_max;
      if (Math.abs(diff) >= 3) parts.push(`${diff > 0 ? "Warming" : "Cooling"} to ${deg(last.t_max)} by ${weekday(parseDate(last.date))}.`);
    }
    return parts.join(" ");
  }
  function renderHourly(f) {
    const host = $("srv-hourly");
    host.replaceChildren();
    const hrs = ((f && f.hourly) || []).filter((h) => num(h.t)).slice(0, 48);
    $("srv-hsrc").textContent = !f ? "" : f.hourly_source === "open-meteo" ? "Open-Meteo + your sensor" : "estimated";
    if (!hrs.length) { host.append(el("div", "note", "No hourly outlook yet.")); return; }
    const CW = 54, W = hrs.length * CW, H = 250, Y0 = 108, Y1 = 160, RB = 228, RH = 30;
    const ts = hrs.map((h) => h.t), lo = Math.min(...ts), hi = Math.max(...ts), span = hi - lo || 1;
    const X = (i) => i * CW + CW / 2, Y = (t) => Y1 - ((t - lo) / span) * (Y1 - Y0);
    const svg = s("svg", { width: W, height: H, viewBox: `0 0 ${W} ${H}`, role: "img", "aria-label": "Hourly forecast" });
    const defs = s("defs", {}, svg);
    const g = s("linearGradient", { id: "tg", x1: 0, y1: Y0, x2: 0, y2: Y1, gradientUnits: "userSpaceOnUse" }, defs);
    s("stop", { offset: 0, "stop-color": tempColor(hi) }, g);
    s("stop", { offset: 1, "stop-color": tempColor(lo) }, g);
    const ga = s("linearGradient", { id: "ta", x1: 0, y1: Y0, x2: 0, y2: RB - RH - 6, gradientUnits: "userSpaceOnUse" }, defs);
    s("stop", { offset: 0, "stop-color": "#fff", "stop-opacity": 0.22 }, ga);
    s("stop", { offset: 1, "stop-color": "#fff", "stop-opacity": 0 }, ga);
    hrs.forEach((h, i) => {
      if (h.is_day === false) s("rect", { x: i * CW, y: 22, width: CW, height: H - 22, fill: "rgba(0,0,20,.16)" }, svg);
      const d = new Date(h.ts * 1000);
      if (i > 0 && d.getHours() === 0) {
        s("line", { x1: i * CW, x2: i * CW, y1: 6, y2: H, stroke: "rgba(255,255,255,.22)", "stroke-dasharray": "2 4" }, svg);
        s("text", { x: i * CW + 6, y: 14, class: "h-day" }, svg).textContent = d.toLocaleDateString(undefined, { weekday: "short" }).toUpperCase();
      }
    });
    const pts = hrs.map((h, i) => ({ x: X(i), y: Y(h.t) }));
    const line = smooth(pts);
    s("path", { d: `${line}L${pts[pts.length - 1].x},${RB - RH - 6}L${pts[0].x},${RB - RH - 6}Z`, fill: "url(#ta)" }, svg);
    s("path", { d: line, fill: "none", stroke: "url(#tg)", "stroke-width": 3, "stroke-linecap": "round" }, svg);
    s("line", { x1: 0, x2: W, y1: RB, y2: RB, stroke: "rgba(255,255,255,.15)" }, svg);
    hrs.forEach((h, i) => {
      const col = s("g", { class: "h-col" }, svg);
      s("rect", { class: "hit", x: i * CW, y: 22, width: CW, height: H - 22, rx: 10 }, col);
      s("text", { x: X(i), y: 38, "text-anchor": "middle", class: "h-time" }, col).textContent = i === 0 ? "Now" : hourLabel(h.ts);
      const ic = s("g", { transform: `translate(${X(i) - 17} 44)` }, col);
      ic.innerHTML = icon(h.icon || h.condition, h.is_day !== false, 34);
      s("text", { x: X(i), y: Y(h.t) - 12, "text-anchor": "middle", class: "h-temp" }, col).textContent = deg(h.t);
      s("circle", { cx: X(i), cy: Y(h.t), r: 3.5, fill: tempColor(h.t), stroke: "rgba(12,22,44,.7)", "stroke-width": 1.5 }, col);
      const rp = h.rain_prob || 0;
      if (rp >= 0.1) {
        const bh = Math.max(2, rp * RH);
        s("rect", { x: X(i) - 8, y: RB - bh, width: 16, height: bh, rx: 4, fill: "#7cc6ff", opacity: 0.35 + 0.65 * rp }, col);
        s("text", { x: X(i), y: RB + 16, "text-anchor": "middle", class: "h-rain" }, col).textContent = Math.round(rp * 100) + "%";
      }
      col.addEventListener("click", (e) => {
        const r = col.getBoundingClientRect();
        const rows = [tipRow(tempColor(h.t), fmt(h.t, 1) + " °C"), el("div", "k", (h.text || COND[h.condition] || "") + " · " + new Date(h.ts * 1000).toLocaleString(undefined, { weekday: "short", hour: "2-digit", minute: "2-digit" }))];
        if (num(h.rain_prob)) rows.push(el("div", "k", "Rain chance " + Math.round(h.rain_prob * 100) + "%" + (num(h.precip_mm) && h.precip_mm > 0 ? ` · ${fmt(h.precip_mm, 1)} mm` : "")));
        if (num(h.wind)) rows.push(el("div", "k", "Wind " + fmt(h.wind) + " km/h"));
        if (num(h.humidity)) rows.push(el("div", "k", "Humidity " + fmt(h.humidity) + "%"));
        showTip(r.left + r.width / 2, r.top + 40, rows);
        e.stopPropagation();
      });
    });
    host.append(svg);
  }
  function renderServer() {
    const st = state.srv;
    if (!srvBase()) {
      banner("srv-banner", "info", "Add your server", "Enter the weather server’s address in Settings to see the blended forecast, the hourly outlook and history.", ["Open settings", openSettings]);
      $("srv-place").textContent = "No server set";
      $("srv-cond").textContent = " ";
      $("srv-temp").textContent = "–";
      return;
    }
    if (st.err) banner("srv-banner", "err", `Can’t reach the server (${hostOf(srvBase())})`, `${st.err}.${st.fc ? " Showing the last data, from " + ago(st.at) + "." : " Check the address in Settings and that the phone can reach it."}`, ["Settings", openSettings]);
    else if (st.devices && !st.devices.length && st.at) banner("srv-banner", "info", "No stations yet", "The server hasn’t received any readings from the ESP8266 yet.");
    else banner("srv-banner");
    const f = st.fc && st.fc.server, L = (st.dev && st.dev.latest) || {};
    if (!st.fc) return;
    const day = isDayNow(f), kind = currentKind(f);
    scenes.server = sceneFor(kind, day);
    const loc = f && f.location && f.location.name;
    $("srv-place").textContent = (loc ? loc + " · " : "") + (st.dev ? st.dev.id : "");
    setTemp($("srv-temp"), L.temperature);
    const m = f && f.now && f.now.model;
    $("srv-cond").textContent = (m && m.text) || COND[kind] || "";
    const td = f && f.today, hl = [];
    if (td && num(td.t_max)) hl.push("H " + deg(td.t_max));
    if (td && num(td.t_min)) hl.push("L " + deg(td.t_min));
    if (m && num(m.apparent_temperature)) hl.push("Feels like " + deg(m.apparent_temperature));
    $("srv-hilo").textContent = hl.join("  ·  ") || " ";
    $("srv-icon").innerHTML = icon(kind, day, 160);
    $("srv-summary").textContent = f ? srvSummary(f) : "";
    renderHourly(f);

    // days
    const note = $("srv-note");
    if (!f) {
      $("srv-daily").replaceChildren();
      note.textContent = (st.fc && st.fc.message) || "Not enough data for a forecast yet.";
    } else {
      const rows = [];
      if (f.today && num(f.today.t_min) && num(f.today.t_max)) rows.push({ ...f.today, day: 0, today: true });
      (f.days || []).forEach((d) => rows.push(d));
      $("srv-dtitle").textContent = `${(f.days || []).length}-day forecast`;
      renderDays($("srv-daily"), rows, { key: "srv", now: L.temperature });
      const method = (f.method || "physics").split("+").map((x) => ({ physics: "local pressure/temperature model", analog: "similar past days", "open-meteo": "Open-Meteo weather model" }[x] || x)).join(" + ");
      const when = f.generated_at || f.issued_at;
      note.textContent = `Blended: ${method}. ${when ? "Updated " + ago(when) + ". " : ""}Tap a day for details.`;
    }

    // right-now cards
    const status = (st.dev && st.dev.status) || {}, cards = [];
    const mm = (f && f.now && f.now.model) || null, tdd = (f && f.today) || {};
    cards.push(humidityCard(L.temperature, L.humidity));
    cards.push(pressureCard(L.pressure_sea, f && f.now && f.now.trend_3h, st.spark));
    if (mm && num(mm.wind_speed)) {
      const wc = card("Wind", fmt(mm.wind_speed), "km/h", `${compass(mm.wind_dir)}${num(mm.wind_gusts) ? " · gusts " + fmt(mm.wind_gusts) : ""}`);
      const rot = (num(mm.wind_dir) ? mm.wind_dir : 0) + 180;
      wc.append(viz(`<circle cx="24" cy="24" r="21" fill="none" stroke="rgba(255,255,255,.18)" stroke-width="1.5"/>
        <text x="24" y="9" text-anchor="middle" font-size="7" fill="rgba(255,255,255,.7)">N</text>
        <g transform="rotate(${rot} 24 24)"><path d="M24 8 L28.5 26 L24 22.5 L19.5 26 Z" fill="#fff"/><line x1="24" y1="22" x2="24" y2="38" stroke="#fff" stroke-width="2" stroke-linecap="round"/></g>`, 48, 48));
      cards.push(wc);
    }
    if (num(L.lux)) cards.push(lightCard(L.lux, f && f.now && f.now.sky));
    if (tdd.sunrise && tdd.sunset) {
      const now = Date.now() / 1000, up = now >= tdd.sunrise && now < tdd.sunset;
      const sc = card(up ? "Sunset" : "Sunrise", clockLabel(up ? tdd.sunset : tdd.sunrise), null, `Daylight ${fmt((tdd.sunset - tdd.sunrise) / 3600, 1)} h`);
      sc.querySelector(".value").classList.add("sm");
      const fr = Math.max(0, Math.min(1, (now - tdd.sunrise) / (tdd.sunset - tdd.sunrise)));
      const a = Math.PI * (1 - fr), x = 50 + 40 * Math.cos(a), y = 46 - 40 * Math.sin(a);
      sc.append(viz(`<path d="M10 46 A40 40 0 0 1 90 46" fill="none" stroke="rgba(255,255,255,.25)" stroke-width="2" stroke-dasharray="3 4"/>
        ${up ? `<path d="M10 46 A40 40 0 0 1 ${x.toFixed(1)} ${y.toFixed(1)}" fill="none" stroke="#FFD34E" stroke-width="2.5"/><circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="6" fill="#FFD34E"/>` : ""}
        <line x1="4" y1="46" x2="96" y2="46" stroke="rgba(255,255,255,.3)"/>`, 100, 50, "inline"));
      cards.push(sc);
    }
    const feels = mm && num(mm.apparent_temperature) ? mm.apparent_temperature : feelsLike(L.temperature, L.humidity);
    cards.push(card("Feels like", deg(feels), null, num(tdd.uv) ? `UV index ${fmt(tdd.uv, 0)} today` : null));
    const rssi = status.rssi, bars = !num(rssi) ? 0 : rssi > -55 ? 4 : rssi > -65 ? 3 : rssi > -75 ? 2 : 1;
    const hc = card("Station", st.dev && st.dev.last_seen ? ago(st.dev.last_seen) : "–", null,
      [num(rssi) ? `Wi-Fi ${rssi} dBm` : null, status.fw ? "fw " + status.fw : null].filter(Boolean).join(" · "));
    hc.querySelector(".value").classList.add("sm");
    hc.append(viz([0, 1, 2, 3].map((i) => `<rect x="${i * 8}" y="${20 - i * 5}" width="5" height="${7 + i * 5}" rx="1.5" fill="${i < bars ? "#fff" : "rgba(255,255,255,.2)"}"/>`).join(""), 30, 30));
    cards.push(hc);
    $("srv-metrics").replaceChildren(...cards);
  }
  async function loadDevices() {
    const st = state.srv;
    st.devices = await srvGet("/api/devices");
    st.dev = st.devices.find((d) => d.id === cfg.device) || st.devices[0] || null;
    syncNative(); // the background alerts need to know which station to read from the server
    return st.dev;
  }
  async function loadServer() {
    const st = state.srv;
    if (!srvBase()) { renderServer(); if (state.tab === "server") header(); return; }
    if (st.busy) return;
    st.busy = true;
    const ck = "srv:" + srvKey() + ":" + (cfg.device || "");
    if (!st.fc) {
      const c = cache.get(ck);
      if (c) { Object.assign(st, c.data); st.at = c.at; }
    }
    busyUI();
    try {
      const dev = await loadDevices();
      if (dev) {
        const id = encodeURIComponent(dev.id);
        const [fc, spark] = await Promise.all([
          srvGet(`/api/devices/${id}/forecast`, 15000),
          srvGet(`/api/devices/${id}/readings?hours=24&bucket=hour`, 15000),
        ]);
        st.fc = fc;
        st.spark = spark.rows;
        cache.set(ck, { devices: st.devices, dev: st.dev, fc, spark: spark.rows });
      }
      st.at = Date.now() / 1000;
      st.err = null;
    } catch (e) {
      st.err = e.message || "no answer";
    }
    st.busy = false;
    busyUI();
    renderServer();
    if (state.tab === "server") { applyScene(); header(); }
  }

  // ================================================================ history tab
  function lineChart(host, metric, rows, from, to) {
    const box = el("div", "chart");
    const h3 = el("h3");
    const key = el("i"); key.style.background = metric.color;
    const pts = rows.filter((r) => num(r[metric.key]) && !(metric.key === "lux" && r.lux < 0)).map((r) => ({ ts: r.ts, v: r[metric.key] }));
    h3.append(key, document.createTextNode(metric.title + " (" + metric.unit + ")"));
    if (pts.length) h3.append(el("b", null, fmt(pts[pts.length - 1].v, metric.dec)));
    box.append(h3);
    host.append(box);
    const W = Math.max(260, box.clientWidth || 340), H = 180, m = { l: 40, r: 10, t: 10, b: 24 };
    const svg = s("svg", { viewBox: `0 0 ${W} ${H}`, role: "img", "aria-label": metric.title + " history" }, box);
    if (!pts.length) { s("text", { x: W / 2, y: H / 2, "text-anchor": "middle", class: "empty" }, svg).textContent = "No data in this range"; return; }
    const vmin = Math.min(...pts.map((p) => p.v)), vmax = Math.max(...pts.map((p) => p.v)), pad = (vmax - vmin) * 0.1 || 1;
    const yt = niceTicks(metric.key === "lux" ? Math.max(0, vmin - pad) : vmin - pad, vmax + pad, 4);
    const X = (ts) => m.l + ((ts - from) / (to - from)) * (W - m.l - m.r), Y = (v) => m.t + (1 - (v - yt.lo) / (yt.hi - yt.lo)) * (H - m.t - m.b);
    const gid = "g" + metric.key;
    const lg = s("linearGradient", { id: gid, x1: 0, y1: 0, x2: 0, y2: 1 }, s("defs", {}, svg));
    s("stop", { offset: 0, "stop-color": metric.color, "stop-opacity": 0.35 }, lg);
    s("stop", { offset: 1, "stop-color": metric.color, "stop-opacity": 0 }, lg);
    const gl = s("g", { class: "gridl" }, svg), ax = s("g", { class: "axis" }, svg);
    yt.ticks.forEach((v) => {
      s("line", { x1: m.l, x2: W - m.r, y1: Y(v), y2: Y(v) }, gl);
      s("text", { x: m.l - 6, y: Y(v) + 4, "text-anchor": "end" }, ax).textContent = compact(v);
    });
    const spanH = (to - from) / 3600, stepH = spanH <= 26 ? 6 : spanH <= 80 ? 24 : spanH <= 200 ? 48 : spanH <= 800 ? 24 * 7 : 24 * 21;
    const tzOff = -new Date().getTimezoneOffset() * 60;
    for (let tk = Math.ceil((from + tzOff) / (stepH * 3600)) * stepH * 3600 - tzOff; tk < to; tk += stepH * 3600) {
      const d = new Date(tk * 1000);
      if (X(tk) < m.l + 14 || X(tk) > W - 14) continue;
      s("text", { x: X(tk), y: H - 6, "text-anchor": "middle" }, ax).textContent =
        stepH < 24 ? (d.getHours() === 0 ? d.toLocaleDateString(undefined, { weekday: "short" }) : hourLabel(tk))
          : stepH <= 48 ? d.toLocaleDateString(undefined, { weekday: "short" }) : d.toLocaleDateString(undefined, { day: "numeric", month: "short" });
    }
    const gaps = pts.slice(1).map((p, i) => p.ts - pts[i].ts).sort((a, b) => a - b);
    const typical = gaps.length ? gaps[Math.floor(gaps.length / 2)] : 3600;
    const segs = [[]];
    pts.forEach((p, i) => { if (i && p.ts - pts[i - 1].ts > Math.max(3 * typical, 1800)) segs.push([]); segs[segs.length - 1].push(p); });
    const bottom = Y(yt.lo);
    segs.forEach((seg) => {
      if (!seg.length) return;
      const xy = seg.map((p) => ({ x: X(p.ts), y: Y(p.v) }));
      const d = smooth(xy);
      s("path", { d: `${d}L${xy[xy.length - 1].x},${bottom}L${xy[0].x},${bottom}Z`, fill: `url(#${gid})` }, svg);
      s("path", { class: "series", d, stroke: metric.color }, svg);
    });
    const last = pts[pts.length - 1];
    s("circle", { class: "dot", cx: X(last.ts), cy: Y(last.v), r: 4.5, fill: metric.color }, svg);
    const hair = s("line", { class: "hair", y1: m.t, y2: H - m.b, visibility: "hidden" }, svg);
    const hd = s("circle", { class: "dot", r: 5, fill: metric.color, visibility: "hidden" }, svg);
    const hit = s("rect", { x: m.l, y: 0, width: W - m.l - m.r, height: H, fill: "transparent" }, svg);
    const near = (cx) => {
      const r = svg.getBoundingClientRect(), ts = from + ((((cx - r.left) / r.width) * W - m.l) / (W - m.l - m.r)) * (to - from);
      let a = 0, b = pts.length - 1;
      while (b - a > 1) { const k = (a + b) >> 1; if (pts[k].ts < ts) a = k; else b = k; }
      return Math.abs(pts[a].ts - ts) < Math.abs(pts[b].ts - ts) ? pts[a] : pts[b];
    };
    const show = (e) => {
      const p = near(e.clientX);
      hair.setAttribute("x1", X(p.ts)); hair.setAttribute("x2", X(p.ts)); hair.setAttribute("visibility", "visible");
      hd.setAttribute("cx", X(p.ts)); hd.setAttribute("cy", Y(p.v)); hd.setAttribute("visibility", "visible");
      const r = svg.getBoundingClientRect();
      showTip(r.left + (X(p.ts) / W) * r.width, r.top + (Y(p.v) / H) * r.height, [tipRow(metric.color, fmt(p.v, metric.dec) + " " + metric.unit),
        el("div", "k", new Date(p.ts * 1000).toLocaleString(undefined, { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" }))]);
      e.stopPropagation();
    };
    const hide = () => { hair.setAttribute("visibility", "hidden"); hd.setAttribute("visibility", "hidden"); };
    hit.addEventListener("pointerdown", show);
    hit.addEventListener("pointermove", show);
    hit.addEventListener("pointerleave", (e) => { if (e.pointerType === "mouse") { hide(); hideTip(); } });
    chartHiders.push(hide);
  }
  let chartHiders = [];
  function renderStats(rows) {
    const host = $("stats");
    host.replaceChildren();
    METRICS.forEach((mt) => {
      const vs = rows.map((r) => r[mt.key]).filter((v) => num(v) && !(mt.key === "lux" && v < 0));
      const c = el("div", "stat");
      const lab = el("div", "label"); const k = el("i"); k.style.background = mt.color; lab.append(k, document.createTextNode(mt.title));
      c.append(lab);
      if (!vs.length) { c.append(el("div", "big", "–")); host.append(c); return; }
      const avg = vs.reduce((a, b) => a + b, 0) / vs.length;
      const big = el("div", "big", mt.key === "lux" ? compact(Math.max(...vs)) : fmt(avg, mt.dec));
      big.append(el("small", null, mt.key === "lux" ? "lx peak" : mt.unit + " avg"));
      c.append(big);
      const mm = el("div", "mm");
      const lo = el("span"); lo.append(document.createTextNode("min "), el("b", null, fmt(Math.min(...vs), mt.dec)));
      const hi = el("span"); hi.append(document.createTextNode("max "), el("b", null, fmt(Math.max(...vs), mt.dec)));
      mm.append(lo, hi);
      c.append(mm);
      host.append(c);
    });
  }
  function renderTable() {
    const wrap = $("tableWrap"), h = state.hist.data;
    wrap.hidden = !state.table;
    $("tableToggle").setAttribute("aria-pressed", String(state.table));
    $("tableToggle").textContent = state.table ? "Hide table" : "Show table";
    if (!state.table || !h) return;
    const tbl = el("table"), hr = el("tr");
    ["Time", "°C", "%", "hPa", "lx"].forEach((x) => hr.append(el("th", null, x)));
    const thead = el("thead"); thead.append(hr); tbl.append(thead);
    const tb = el("tbody");
    h.rows.slice().reverse().slice(0, 1500).forEach((r) => {
      const tr = el("tr");
      tr.append(el("td", null, new Date(r.ts * 1000).toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" })),
        ...METRICS.map((m) => el("td", null, m.key === "lux" && r.lux < 0 ? "–" : fmt(r[m.key], m.dec))));
      tb.append(tr);
    });
    tbl.append(tb);
    wrap.replaceChildren(tbl);
  }
  function renderHistory() {
    const st = state.hist;
    if (!srvBase()) {
      banner("hist-banner", "info", "Add your server", "History is kept by the weather server. Enter its address in Settings.", ["Open settings", openSettings]);
      $("charts").replaceChildren(); $("stats").replaceChildren();
      return;
    }
    if (st.err) banner("hist-banner", "err", "Can’t load history", `${st.err}.${st.data ? " Showing the last data." : ""}`, ["Retry", () => loadHistory(true)]);
    else banner("hist-banner");
    const h = st.data;
    if (!h) return;
    renderStats(h.rows);
    const charts = $("charts");
    charts.classList.toggle("loading", st.busy);
    if (state.tab !== "history") return; // charts need the page to be visible to measure
    chartHiders = [];
    charts.replaceChildren();
    METRICS.forEach((mt) => lineChart(charts, mt, h.rows, h.from, h.to));
    renderTable();
    $("hist-note").textContent = `${h.rows.length.toLocaleString()} readings${h.bucket ? `, averaged per ${h.bucket}` : ""}. Touch a chart to read values.`;
  }
  async function loadHistory(force) {
    const st = state.hist;
    if (!srvBase()) { renderHistory(); return; }
    if (st.busy) return;
    st.busy = true;
    $("charts").classList.add("loading");
    busyUI();
    try {
      if (!state.srv.dev) await loadDevices();
      const dev = state.srv.dev;
      if (dev) {
        const ck = `hist:${srvKey()}:${dev.id}:${st.hours}`;
        if (!st.data || st.key !== ck) { const c = cache.get(ck); if (c) st.data = c.data; }
        st.key = ck;
        st.data = await srvGet(`/api/devices/${encodeURIComponent(dev.id)}/readings?hours=${st.hours}`, 20000);
        cache.set(ck, st.data);
      }
      st.err = null;
    } catch (e) {
      st.err = e.message || "no answer";
    }
    st.busy = false;
    busyUI();
    renderHistory();
    if (state.tab === "history") header();
  }

  // ================================================================ chrome: header, tabs, refresh
  function header() {
    $("title").textContent = TITLES[state.tab];
    let sub = "";
    if (state.tab === "esp") {
      const st = state.esp;
      const via = st.data && st.data.via_server;
      sub = (via ? "via server" : hostOf(espBase())) + (st.at ? " · " + (st.err ? "offline" : via && st.data.measured_at ? "measured " + ago(st.data.measured_at) : "updated " + ago(st.at)) : "");
    } else if (state.tab === "server") {
      const f = state.srv.fc && state.srv.fc.server;
      sub = srvBase() ? ((f && f.location && f.location.name) || hostOf(srvBase())) + (state.srv.at ? " · " + (state.srv.err ? "offline" : "updated " + ago(state.srv.at)) : "") : "server not set";
    } else {
      sub = state.srv.dev ? state.srv.dev.id + " · last " + { 24: "24 hours", 72: "3 days", 168: "7 days", 720: "30 days", 2160: "90 days" }[state.hist.hours] : "";
    }
    $("subtitle").textContent = sub || " ";
    const live = $("live");
    let cls = "";
    if (state.tab === "esp") cls = state.esp.err ? "err" : state.esp.data ? (state.esp.data.via_server ? "stale" : "ok") : "";
    else {
      const d = state.srv.dev;
      if (state.srv.err) cls = "err";
      else if (d) cls = Date.now() / 1000 - d.last_seen < 15 * 60 ? "ok" : "stale";
    }
    live.className = "live " + cls;
  }
  function busyUI() {
    const busy = state.tab === "esp" ? state.esp.busy : state.tab === "server" ? state.srv.busy : state.hist.busy;
    $("refresh").classList.toggle("spin", busy);
    const p = $("ptr");
    if (!busy && p.classList.contains("busy")) { p.classList.remove("busy"); p.style.transform = ""; p.style.opacity = ""; }
  }
  const scrollPos = {};
  function showTab(tab, noScroll) {
    if (!TITLES[tab]) tab = "esp";
    hideTip();
    if (!noScroll) scrollPos[state.tab] = scrollY;
    state.tab = tab;
    localStorage.setItem("tab", tab);
    document.querySelectorAll(".tabs button").forEach((b) => b.classList.toggle("on", b.dataset.tab === tab));
    $("page-esp").hidden = tab !== "esp";
    $("page-server").hidden = tab !== "server";
    $("page-history").hidden = tab !== "history";
    window.scrollTo(0, scrollPos[tab] || 0);
    applyScene();
    header();
    busyUI();
    const stale = (at) => Date.now() / 1000 - at > 60;
    if (tab === "esp" && (!state.esp.data || stale(state.esp.at))) loadEsp();
    if (tab === "server" && (!state.srv.fc || stale(state.srv.at))) loadServer();
    if (tab === "history") { if (!state.hist.data || state.hist.err) loadHistory(); else renderHistory(); }
  }
  function refresh() {
    if (state.tab === "esp") loadEsp(true);
    else if (state.tab === "server") loadServer();
    else loadHistory(true);
  }

  // pull to refresh
  (() => {
    const p = $("ptr");
    let y0 = null, dy = 0;
    addEventListener("touchstart", (e) => {
      if (scrollY <= 0 && !document.body.classList.contains("sheet-open") && e.touches.length === 1) { y0 = e.touches[0].clientY; dy = 0; }
      else y0 = null;
    }, { passive: true });
    addEventListener("touchmove", (e) => {
      if (y0 == null) return;
      dy = e.touches[0].clientY - y0;
      if (dy <= 0 || scrollY > 0) { p.classList.remove("pulling"); p.style.transform = ""; p.style.opacity = ""; return; }
      const d = Math.min(90, dy * 0.5);
      p.classList.add("pulling");
      p.style.transform = `translateY(${d - 20}px) rotate(${d * 4}deg)`;
      p.style.opacity = Math.min(1, d / 60);
    }, { passive: true });
    addEventListener("touchend", () => {
      if (y0 == null) return;
      p.classList.remove("pulling");
      if (dy * 0.5 > 60) {
        p.classList.add("busy");
        p.style.transform = "translateY(30px)";
        p.style.opacity = 1;
        refresh();
        setTimeout(busyUI, 400);
      } else { p.style.transform = ""; p.style.opacity = ""; }
      y0 = null;
    });
  })();

  // ================================================================ settings sheet
  function openSettings() {
    hideTip();
    $("set-esp").value = cfg.esp;
    $("set-server").value = cfg.server;
    $("set-server-remote").value = cfg.serverRemote;
    $("set-use-server").checked = !!cfg.useServer;
    $("set-frost").checked = !!cfg.alertFrost;
    $("set-frost-below").value = cfg.frostBelow;
    $("set-rain").checked = !!cfg.alertRain;
    alertHint();
    fillDevices();
    $("testOut").replaceChildren();
    $("scrim").hidden = false;
    $("sheet").classList.add("open");
    $("sheet").setAttribute("aria-hidden", "false");
    document.body.classList.add("sheet-open");
  }
  function closeSettings() {
    $("sheet").classList.remove("open");
    $("sheet").setAttribute("aria-hidden", "true");
    $("scrim").hidden = true;
    document.body.classList.remove("sheet-open");
    document.activeElement && document.activeElement.blur && document.activeElement.blur();
  }
  function fillDevices() {
    const list = state.srv.devices || [];
    $("set-device-wrap").hidden = list.length < 2;
    $("set-device").replaceChildren(...list.map((d) => { const o = el("option", null, d.id); o.value = d.id; return o; }));
    if (state.srv.dev) $("set-device").value = state.srv.dev.id;
  }
  async function testConnections() {
    const out = $("testOut"), espU = base($("set-esp").value || "weather-esp.local"), srvU = base($("set-server").value);
    out.replaceChildren();
    const line = (label) => { const d = el("div"); const st = el("span", null, "…"); d.append(st, document.createTextNode(" " + label)); out.append(d); return st; };
    const a = line("Station " + hostOf(espU)), b = srvU ? line("Server " + hostOf(srvU)) : null;
    const t0 = Date.now();
    getJSON(espU + "/api/forecast", 9000)
      .then((j) => { a.className = "ok"; a.textContent = "✓"; a.parentNode.append(document.createTextNode(` — ${num(j.current && j.current.temperature) ? fmt(j.current.temperature, 1) + " °C, " : ""}${Date.now() - t0} ms`)); })
      .catch((e) => { a.className = "bad"; a.textContent = "✕"; a.parentNode.append(document.createTextNode(" — " + e.message)); });
    if (b) getJSON(srvU + "/api/devices", 9000)
      .then((list) => {
        b.className = "ok"; b.textContent = "✓"; b.parentNode.append(document.createTextNode(` — ${list.length} station${list.length === 1 ? "" : "s"}`));
        state.srv.devices = list; fillDevices();
      })
      .catch((e) => { b.className = "bad"; b.textContent = "✕"; b.parentNode.append(document.createTextNode(" — " + e.message)); });
  }
  function saveSettings() {
    const espChanged = base($("set-esp").value) !== espBase(), srvChanged = base($("set-server").value) !== base(cfg.server) || base($("set-server-remote").value) !== base(cfg.serverRemote);
    const devChanged = !$("set-device-wrap").hidden && $("set-device").value !== cfg.device;
    cfg.esp = $("set-esp").value.trim() || "weather-esp.local";
    cfg.server = $("set-server").value.trim();
    cfg.serverRemote = $("set-server-remote").value.trim();
    cfg.useServer = $("set-use-server").checked;
    if (!$("set-device-wrap").hidden) cfg.device = $("set-device").value;
    cfg.alertFrost = $("set-frost").checked;
    const fb = parseFloat($("set-frost-below").value);
    cfg.frostBelow = isNaN(fb) ? 3 : Math.max(-30, Math.min(30, fb));
    cfg.alertRain = $("set-rain").checked;
    saveCfg();
    syncNative();
    if ((cfg.alertFrost || cfg.alertRain) && Native && Native.requestNotifications) Native.requestNotifications();
    closeSettings();
    if (espChanged) { Object.assign(state.esp, { data: null, at: 0, err: null }); loadEsp(true); }
    if (srvChanged || devChanged) {
      Object.assign(state.srv, { devices: [], dev: null, fc: null, spark: null, at: 0, err: null });
      Object.assign(state.hist, { data: null, err: null, key: "" });
      loadServer().then(() => { if (state.tab === "history") loadHistory(true); });
    }
    header();
  }

  // ================================================================ events
  $("tabs").addEventListener("click", (e) => { const b = e.target.closest("button"); if (b) showTab(b.dataset.tab); });
  $("refresh").addEventListener("click", refresh);
  $("openSettings").addEventListener("click", openSettings);
  $("scrim").addEventListener("click", closeSettings);
  $("saveBtn").addEventListener("click", saveSettings);
  $("testBtn").addEventListener("click", testConnections);
  // Open the station's own page in the system browser. On the phone the app resolves the
  // station's .local name to its IP first, because phone browsers can't resolve .local.
  function openEspInBrowser() {
    const host = ($("set-esp").value || "").trim() || cfg.esp || "weather-esp.local";
    const url = base(host) + "/";
    if (Native && Native.openInBrowser) Native.openInBrowser(url);
    else window.open(url, "_blank", "noopener");
  }
  $("openEspBtn").addEventListener("click", openEspInBrowser);
  $("ranges").addEventListener("click", (e) => {
    const b = e.target.closest("button"); if (!b) return;
    [...$("ranges").children].forEach((x) => { x.classList.toggle("on", x === b); x.setAttribute("aria-checked", String(x === b)); });
    state.hist.hours = +b.dataset.h;
    header();
    loadHistory(true);
  });
  $("tableToggle").addEventListener("click", () => { state.table = !state.table; renderTable(); });
  document.addEventListener("pointerdown", () => { hideTip(); chartHiders.forEach((h) => h()); });
  addEventListener("scroll", () => { hideTip(); document.querySelector(".topbar").classList.toggle("solid", scrollY > 10); }, { passive: true });
  let rt;
  addEventListener("resize", () => { clearTimeout(rt); rt = setTimeout(() => state.tab === "history" && renderHistory(), 200); });
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") showTab(state.tab, true); });

  // called by the Android back button: returns true when the app handled it
  window.App = {
    back() {
      if (document.body.classList.contains("sheet-open")) { closeSettings(); return true; }
      if (!tip.hidden) { hideTip(); return true; }
      if (state.tab !== "esp") { showTab("esp"); return true; }
      return false;
    },
    insets(top, bottom) {
      document.documentElement.style.setProperty("--sat", top + "px");
      document.documentElement.style.setProperty("--sab", bottom + "px");
    },
  };

  function alertHint() {
    const h = $("alertHint"), b = $("testNotify");
    if (!(Native && Native.setConfig)) {
      h.textContent = "Alerts work in the Android app.";
      b.hidden = true;
      return;
    }
    const allowed = !Native.notificationsAllowed || Native.notificationsAllowed();
    h.className = "hint" + (allowed ? "" : " warn");
    h.textContent = allowed
      ? "Checked every 15 minutes in the background while the phone is on the station’s Wi-Fi, and on every refresh while the app is open."
      : "Notifications are turned off for this app. Allow them when asked, or in Android Settings → Apps → Weather Station → Notifications.";
  }
  $("esp-use-server").addEventListener("change", (e) => {
    cfg.useServer = e.target.checked;
    saveCfg();
    syncNative();
    if (!cfg.useServer && state.esp.data && state.esp.data.via_server) { state.esp.err = state.esp.espErr; renderEsp(); }
    loadEsp(true);
  });
  $("testNotify").addEventListener("click", () => {
    if (!(Native && Native.testNotification)) return;
    if (Native.notificationsAllowed && !Native.notificationsAllowed()) { Native.requestNotifications(); return; }
    Native.testNotification();
  });
  App.notifyPermission = () => alertHint();

  // ================================================================ start
  initSky();
  syncNative();
  if ((cfg.alertFrost || cfg.alertRain) && Native && Native.requestNotifications) Native.requestNotifications();
  $("about").textContent = `Weather Station app ${Native && Native.version ? Native.version() : "(browser)"} · data stays on your network`;
  // show cached data immediately, then refresh
  const ce = cache.get("esp:" + espBase());
  if (ce) { state.esp.data = ce.data; state.esp.at = ce.at; renderEsp(); }
  renderServer();
  showTab(state.tab, true);
  if (state.tab !== "esp") loadEsp();
  if (state.tab !== "server" && srvBase()) loadServer();
  setInterval(() => { if (document.visibilityState === "visible" && state.tab === "esp") loadEsp(); }, 60 * 1000);
  setInterval(() => { if (document.visibilityState === "visible") { if (state.tab === "server") loadServer(); header(); } }, 5 * 60 * 1000);
  setInterval(header, 30 * 1000);
})();
