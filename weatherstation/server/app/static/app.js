// Weather station dashboard - vanilla JS, no build step, no dependencies.
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const NS = "http://www.w3.org/2000/svg";
  const state = { hours: 72, device: null, src: "server", hist: null, spark: null, fc: null, dev: null, table: false, open: new Set() };
  const METRICS = [
    { key: "temperature", title: "Temperature", unit: "°C", dec: 1, color: "var(--c-temp)" },
    { key: "humidity", title: "Humidity", unit: "%", dec: 0, color: "var(--c-hum)" },
    { key: "pressure_sea", title: "Pressure (sea level)", unit: "hPa", dec: 1, color: "var(--c-press)" },
    { key: "lux", title: "Light", unit: "lx", dec: 0, color: "var(--c-light)" },
  ];
  const COND = { sunny: "Sunny", partly_cloudy: "Partly cloudy", cloudy: "Cloudy", showers: "Showers", rain: "Rain", storm: "Thunderstorm", fog: "Fog", snow: "Snow" };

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
  const num = (v) => v != null && !isNaN(v);
  const fmt = (v, d = 0) => (num(v) ? Number(v).toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d }) : "–");
  const deg = (v) => (num(v) ? Math.round(v) + "°" : "–");
  const hourLabel = (ts) => new Date(ts * 1000).toLocaleTimeString(undefined, { hour: "numeric" });
  const clockLabel = (ts) => new Date(ts * 1000).toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
  const dayName = (date, i) => (i === 0 ? "Today" : i === 1 ? "Tomorrow" : date.toLocaleDateString(undefined, { weekday: "long" }));
  const parseDate = (iso) => new Date(iso + "T12:00:00");
  function ago(ts) {
    const sec = Date.now() / 1000 - ts;
    if (sec < 90) return "just now";
    if (sec < 3600) return Math.round(sec / 60) + " min ago";
    if (sec < 86400) return Math.round(sec / 3600) + " h ago";
    return Math.round(sec / 86400) + " d ago";
  }
  async function getJSON(url) {
    const r = await fetch(url);
    if (!r.ok) throw new Error(url + " → " + r.status);
    return r.json();
  }
  function dewPoint(t, rh) {
    if (!num(t) || !num(rh) || rh <= 0) return null;
    const a = 17.62, b = 243.12, g = Math.log(rh / 100) + (a * t) / (b + t);
    return (b * g) / (a - g);
  }
  function compass(d) {
    if (!num(d)) return "";
    return ["N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"][Math.round(d / 22.5) % 16];
  }
  // temperature -> colour (cold blue ... hot red) for range bars & curves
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
    for (let i = 0; i < n - 1; i++) { dx[i] = pts[i + 1].x - pts[i].x; m[i] = (pts[i + 1].y - pts[i].y) / dx[i]; }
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

  // ================================================================ icons
  // Static, code-defined SVG markup (no user data) - safe for innerHTML.
  const CLOUD = (fill, tx = 0, ty = 0, sc = 1) =>
    `<g class="float" transform="translate(${tx} ${ty}) scale(${sc})" fill="${fill}">
       <circle cx="22" cy="38" r="10"/><circle cx="34" cy="30" r="14"/><circle cx="46" cy="38" r="10"/>
       <rect x="12" y="34" width="44" height="14" rx="7"/></g>`;
  const SUN = (cx, cy, r) =>
    `<g><g class="rays" stroke="#FFD34E" stroke-width="3" stroke-linecap="round">${[0, 45, 90, 135, 180, 225, 270, 315]
      .map((a) => { const c = Math.cos((a * Math.PI) / 180), sn = Math.sin((a * Math.PI) / 180);
        return `<line x1="${(cx + c * (r + 4)).toFixed(1)}" y1="${(cy + sn * (r + 4)).toFixed(1)}" x2="${(cx + c * (r + 9)).toFixed(1)}" y2="${(cy + sn * (r + 9)).toFixed(1)}"/>`; }).join("")}</g>
     <circle cx="${cx}" cy="${cy}" r="${r}" fill="url(#sunG)"/></g>`;
  const MOON = (cx, cy, r) =>
    `<g><mask id="mm${cx}${cy}"><rect width="64" height="64" fill="#fff"/><circle cx="${cx + r * 0.55}" cy="${cy - r * 0.35}" r="${r}" fill="#000"/></mask>
     <circle cx="${cx}" cy="${cy}" r="${r}" fill="#F4F0CF" mask="url(#mm${cx}${cy})"/></g>`;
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
    for (let i = 0; i < 90; i++) {
      const st = el("span");
      st.style.left = Math.random() * 100 + "%";
      st.style.top = Math.random() * 70 + "%";
      st.style.animationDelay = Math.random() * 4 + "s";
      st.style.opacity = 0.3 + Math.random() * 0.7;
      stars.append(st);
    }
    const clouds = $("clouds");
    for (let i = 0; i < 7; i++) {
      const c = el("span");
      const w = 260 + Math.random() * 380;
      c.style.width = w + "px";
      c.style.height = w * 0.42 + "px";
      c.style.top = Math.random() * 60 + "%";
      c.style.animationDuration = 90 + Math.random() * 120 + "s";
      c.style.animationDelay = -Math.random() * 200 + "s";
      clouds.append(c);
    }
  }
  function setScene(kind, isDay) {
    const map = { sunny: "clear", partly_cloudy: isDay ? "clear" : "cloudy", cloudy: "cloudy", showers: "rain", rain: "rain", storm: "storm", fog: "fog", snow: "snow" };
    let sc = map[kind] || "cloudy";
    if (sc !== "storm" && sc !== "fog") sc += isDay ? "-day" : "-night";
    document.body.className = "scene-" + sc;
  }

  // ================================================================ tooltip
  const tip = $("tip");
  function showTip(x, y, rows) {
    tip.replaceChildren(...rows);
    tip.hidden = false;
    const w = tip.offsetWidth, h = tip.offsetHeight;
    let left = x + 16, top = y - h - 12;
    if (left + w > innerWidth - 8) left = x - w - 16;
    if (top < 8) top = y + 18;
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

  // ================================================================ hero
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
  function renderHero() {
    const f = state.fc && state.fc.server, L = (state.dev && state.dev.latest) || {};
    const day = isDayNow(f), kind = currentKind(f);
    setScene(kind, day);
    const loc = f && f.location && f.location.name;
    $("place").textContent = (loc ? loc + " · " : "") + "Station " + state.device;
    const t = $("temp");
    t.replaceChildren();
    if (num(L.temperature)) {
      t.append(document.createTextNode(Math.round(L.temperature)));
      const sup = document.createElement("sup"); sup.textContent = "°C"; t.append(sup);
    } else t.textContent = "–";
    const m = f && f.now && f.now.model;
    $("cond").textContent = (m && m.text) || COND[kind] || "";
    const td = f && f.today;
    const hl = [];
    if (td && num(td.t_max)) hl.push("H " + deg(td.t_max));
    if (td && num(td.t_min)) hl.push("L " + deg(td.t_min));
    if (m && num(m.apparent_temperature)) hl.push("Feels like " + deg(m.apparent_temperature));
    $("hilo").textContent = hl.join("  ·  ") || " ";
    $("heroIcon").innerHTML = icon(kind, day, 200);
    $("summary").textContent = f ? summary(f) : "";
  }
  function summary(f) {
    const parts = [];
    if (f.now && f.now.text) parts.push(f.now.text + ".");
    const tr = f.now && f.now.trend_3h;
    if (num(tr) && Math.abs(tr) >= 0.5) parts.push(`Pressure ${tr > 0 ? "rising" : "falling"} (${tr > 0 ? "+" : ""}${fmt(tr, 1)} hPa in 3 h).`);
    const hr = (f.hourly || []).find((h) => h.rain_prob >= 0.5);
    if (hr && f.hourly_source === "open-meteo") {
      const when = new Date(hr.ts * 1000);
      const sameDay = when.toDateString() === new Date().toDateString();
      parts.push(`Rain likely ${sameDay ? "from" : "tomorrow from"} ${clockLabel(hr.ts)} (${Math.round(hr.rain_prob * 100)}%).`);
    } else {
      const dr = (f.days || []).find((d) => d.rain_prob >= 0.5);
      if (dr) parts.push(`Rain likely ${dr.day === 1 ? "tomorrow" : "on " + parseDate(dr.date).toLocaleDateString(undefined, { weekday: "long" })} (${Math.round(dr.rain_prob * 100)}%).`);
      else if (f.days && f.days.length) parts.push(`No significant rain expected over the next ${f.days.length} days.`);
    }
    const days = f.days || [];
    if (days.length >= 3 && f.today && num(f.today.t_max)) {
      const last = days[days.length - 1], diff = last.t_max - f.today.t_max;
      if (Math.abs(diff) >= 3) parts.push(`${diff > 0 ? "Warming" : "Cooling"} to ${deg(last.t_max)} by ${parseDate(last.date).toLocaleDateString(undefined, { weekday: "long" })}.`);
    }
    return parts.join(" ");
  }

  // ================================================================ metric cards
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
    const W = 200, H = 40, vs = pts.map((p) => p[key]), lo = Math.min(...vs), hi = Math.max(...vs), r = hi - lo || 1;
    const t0 = pts[0].ts, t1 = pts[pts.length - 1].ts || t0 + 1;
    const xy = pts.map((p) => ({ x: ((p.ts - t0) / (t1 - t0)) * W, y: 4 + (1 - (p[key] - lo) / r) * (H - 8) }));
    const svg = s("svg", { class: "spark", viewBox: `0 0 ${W} ${H}`, preserveAspectRatio: "none", "aria-hidden": "true" });
    s("path", { d: smooth(xy), fill: "none", stroke: color, "stroke-width": 2, "vector-effect": "non-scaling-stroke" }, svg);
    return svg;
  }
  function renderMetrics() {
    const f = state.fc && state.fc.server, L = (state.dev && state.dev.latest) || {}, st = (state.dev && state.dev.status) || {};
    const m = (f && f.now && f.now.model) || null, td = (f && f.today) || {};
    const cards = [];

    // humidity ring
    const dp = dewPoint(L.temperature, L.humidity);
    const hc = card("Humidity", fmt(L.humidity), "%", dp != null ? `Dew point ${deg(dp)}` : null);
    if (num(L.humidity)) {
      const C = 2 * Math.PI * 22, f2 = Math.max(0, Math.min(1, L.humidity / 100));
      hc.append(viz(`<circle cx="28" cy="28" r="22" fill="none" stroke="rgba(255,255,255,.14)" stroke-width="6"/>
        <circle cx="28" cy="28" r="22" fill="none" stroke="#6fd3ff" stroke-width="6" stroke-linecap="round"
          stroke-dasharray="${(C * f2).toFixed(1)} ${C.toFixed(1)}" transform="rotate(-90 28 28)"/>`, 56, 56));
    }
    cards.push(hc);

    // pressure + trend + sparkline
    const tr = f && f.now && f.now.trend_3h;
    const arrow = !num(tr) ? "" : tr >= 0.5 ? "↗ " : tr <= -0.5 ? "↘ " : "→ ";
    const pc = card("Pressure", fmt(L.pressure_sea), "hPa", num(tr) ? `${arrow}${tr > 0 ? "+" : ""}${fmt(tr, 1)} hPa / 3 h` : "trend after 3 h of data");
    const sp = sparkline(state.spark, "pressure_sea", "#c3a6ff");
    if (sp) pc.insertBefore(sp, pc.lastChild);
    cards.push(pc);

    // light
    if (num(L.lux)) {
      const lc = card("Light", compact(L.lux), "lx", f && f.now && f.now.sky && f.now.sky !== "unknown" ? "Sky: " + f.now.sky.replace("_", " ") : "BH1750 sensor");
      const bar = el("div", "lightbar"), i = el("i");
      i.style.width = Math.min(100, (Math.log10(1 + L.lux) / Math.log10(100001)) * 100) + "%";
      bar.append(i);
      lc.insertBefore(bar, lc.lastChild);
      cards.push(lc);
    }

    // wind (model)
    if (m && num(m.wind_speed)) {
      const wc = card("Wind", fmt(m.wind_speed), "km/h", `${compass(m.wind_dir)}${num(m.wind_gusts) ? " · gusts " + fmt(m.wind_gusts) : ""}`);
      const rot = (num(m.wind_dir) ? m.wind_dir : 0) + 180;
      wc.append(viz(`<circle cx="28" cy="28" r="24" fill="none" stroke="rgba(255,255,255,.18)" stroke-width="1.5"/>
        <text x="28" y="10" text-anchor="middle" font-size="8" fill="rgba(255,255,255,.7)">N</text>
        <g transform="rotate(${rot} 28 28)"><path d="M28 10 L33 30 L28 26 L23 30 Z" fill="#fff"/><line x1="28" y1="26" x2="28" y2="44" stroke="#fff" stroke-width="2" stroke-linecap="round"/></g>`, 56, 56, "inline"));
      cards.push(wc);
    }

    // sun arc
    if (td.sunrise && td.sunset) {
      const now = Date.now() / 1000, up = now >= td.sunrise && now < td.sunset;
      const sc = card(up ? "Sunset" : "Sunrise", clockLabel(up ? td.sunset : td.sunrise), null,
        `${up ? "Sunrise" : "Sunset"} ${clockLabel(up ? td.sunrise : td.sunset)} · daylight ${fmt((td.sunset - td.sunrise) / 3600, 1)} h`);
      sc.querySelector(".value").classList.add("sm");
      const fr = Math.max(0, Math.min(1, (now - td.sunrise) / (td.sunset - td.sunrise)));
      const a = Math.PI * (1 - fr), x = 50 + 40 * Math.cos(a), y = 46 - 40 * Math.sin(a);
      sc.append(viz(`<path d="M10 46 A40 40 0 0 1 90 46" fill="none" stroke="rgba(255,255,255,.25)" stroke-width="2" stroke-dasharray="3 4"/>
        ${up ? `<path d="M10 46 A40 40 0 0 1 ${x.toFixed(1)} ${y.toFixed(1)}" fill="none" stroke="#FFD34E" stroke-width="2.5"/>
        <circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="6" fill="#FFD34E"/>` : ""}
        <line x1="4" y1="46" x2="96" y2="46" stroke="rgba(255,255,255,.3)"/>`, 100, 50, "inline"));
      cards.push(sc);
    }

    // feels like / UV
    const feels = m && num(m.apparent_temperature) ? m.apparent_temperature : L.temperature;
    cards.push(card("Feels like", deg(feels), null, num(td.uv) ? `UV index ${fmt(td.uv, 0)} today` : dp != null ? `Dew point ${deg(dp)}` : null));

    // station health
    const rssi = st.rssi;
    const bars = !num(rssi) ? 0 : rssi > -55 ? 4 : rssi > -65 ? 3 : rssi > -75 ? 2 : 1;
    const hcard = card("Station", state.dev && state.dev.last_seen ? ago(state.dev.last_seen) : "–", null,
      [num(rssi) ? `Wi-Fi ${rssi} dBm` : null, st.fw ? "fw " + st.fw : null, f ? f.history_hours + " h history" : null].filter(Boolean).join(" · "));
    hcard.querySelector(".value").classList.add("sm");
    hcard.append(viz([0, 1, 2, 3].map((i) => `<rect x="${i * 9}" y="${24 - i * 6}" width="6" height="${8 + i * 6}" rx="1.5" fill="${i < bars ? "#fff" : "rgba(255,255,255,.2)"}"/>`).join(""), 34, 34, "inline"));
    cards.push(hcard);

    $("metrics").replaceChildren(...cards);
  }

  // ================================================================ hourly strip
  function renderHourly() {
    const f = state.fc && state.fc.server;
    const host = $("hourly");
    host.replaceChildren();
    const hrs = ((f && f.hourly) || []).filter((h) => num(h.t)).slice(0, 48);
    $("hourlySrc").textContent = !f ? "" : f.hourly_source === "open-meteo" ? "Open-Meteo, corrected to your sensor" : "estimated from local forecast";
    if (!hrs.length) { host.append(el("div", "note", "No hourly outlook yet.")); return; }
    const CW = 58, W = hrs.length * CW, H = 262, Y0 = 110, Y1 = 166, RB = 240, RH = 32;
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

    // night shading + midnight separators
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
      const col = s("g", { class: "h-col", tabindex: 0 }, svg);
      s("rect", { class: "hit", x: i * CW, y: 22, width: CW, height: H - 22, rx: 10 }, col);
      s("text", { x: X(i), y: 38, "text-anchor": "middle", class: "h-time" }, col).textContent = i === 0 ? "Now" : hourLabel(h.ts);
      const ic = s("g", { transform: `translate(${X(i) - 18} 44)` }, col);
      ic.innerHTML = icon(h.icon || h.condition, h.is_day !== false, 36);
      s("text", { x: X(i), y: Y(h.t) - 12, "text-anchor": "middle", class: "h-temp" }, col).textContent = deg(h.t);
      s("circle", { cx: X(i), cy: Y(h.t), r: 3.5, fill: tempColor(h.t), stroke: "rgba(12,22,44,.7)", "stroke-width": 1.5 }, col);
      const rp = h.rain_prob || 0;
      if (rp >= 0.1) {
        const bh = Math.max(2, rp * RH);
        s("rect", { x: X(i) - 8, y: RB - bh, width: 16, height: bh, rx: 4, fill: "#7cc6ff", opacity: 0.35 + 0.65 * rp }, col);
      }
      if (rp >= 0.1) s("text", { x: X(i), y: RB + 16, "text-anchor": "middle", class: "h-rain" }, col).textContent = Math.round(rp * 100) + "%";
      const show = (cx, cy) => {
        const rows = [tipRow(tempColor(h.t), fmt(h.t, 1) + " °C"), el("div", "k", (h.text || COND[h.condition] || "") + " · " + new Date(h.ts * 1000).toLocaleString(undefined, { weekday: "short", hour: "2-digit", minute: "2-digit" }))];
        if (num(h.rain_prob)) rows.push(el("div", "k", "Rain chance " + Math.round(h.rain_prob * 100) + "%" + (num(h.precip_mm) && h.precip_mm > 0 ? ` · ${fmt(h.precip_mm, 1)} mm` : "")));
        if (num(h.wind)) rows.push(el("div", "k", "Wind " + fmt(h.wind) + " km/h"));
        if (num(h.humidity)) rows.push(el("div", "k", "Humidity " + fmt(h.humidity) + "%"));
        showTip(cx, cy, rows);
      };
      col.addEventListener("pointermove", (e) => show(e.clientX, e.clientY));
      col.addEventListener("pointerleave", hideTip);
      col.addEventListener("focus", () => { const r = col.getBoundingClientRect(); show(r.left + r.width / 2, r.top + 60); });
      col.addEventListener("blur", hideTip);
    });
    host.append(svg);
  }

  // ================================================================ daily list
  function renderDaily() {
    const fc = state.fc, f = fc && fc[state.src], host = $("daily"), note = $("fcnote");
    host.replaceChildren();
    if (!f) {
      note.textContent = state.src === "device" ? "The station hasn’t sent its own forecast yet." : (fc && fc.message) || "Not enough data for a forecast yet.";
      return;
    }
    const rows = [];
    const server = state.src === "server";
    if (server && f.today && num(f.today.t_min) && num(f.today.t_max)) rows.push({ ...f.today, day: 0, today: true });
    (f.days || []).forEach((d) => rows.push(d));
    $("dailyTitle").textContent = `${(f.days || []).length}-day forecast`;
    const all = rows.flatMap((d) => [d.t_min, d.t_max]).filter(num);
    const lo = Math.floor(Math.min(...all)), hi = Math.ceil(Math.max(...all)), span = hi - lo || 1;
    const curT = state.dev && state.dev.latest && state.dev.latest.temperature;

    rows.forEach((d, idx) => {
      const date = d.date ? parseDate(d.date) : new Date(Date.now() + d.day * 86400000);
      const row = el("div", "drow" + (state.open.has(state.src + d.day) ? " open" : ""));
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
      if (d.today && num(curT)) { const nd = el("div", "now"); nd.style.left = ((curT - lo) / span) * 100 + "%"; nd.title = "now " + deg(curT); track.append(nd); }
      trackBox.append(track);
      if (num(d.confidence) && !d.today) {
        const cf = el("div", "dconf");
        cf.title = `confidence ${d.confidence}%`;
        for (let i = 0; i < 5; i++) { const dot = el("i", i < Math.round(d.confidence / 20) ? "on" : ""); cf.append(dot); }
        trackBox.append(cf);
      }
      const chev = el("div", "chev");
      chev.innerHTML = `<svg width="14" height="14" viewBox="0 0 14 14"><path d="M3 5l4 4 4-4" stroke="#fff" stroke-width="1.8" fill="none" stroke-linecap="round"/></svg>`;
      head.append(name, ic, rain, tmin, trackBox, tmax, chev);

      // details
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
        const src = el("div", "sources");
        const S = d.sources;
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
        open ? state.open.add(state.src + d.day) : state.open.delete(state.src + d.day);
      });
      row.append(head, det);
      host.append(row);
    });

    const when = f.generated_at || f.issued_at;
    const method = server
      ? (f.method || "physics").split("+").map((x) => ({ physics: "local pressure/temperature model", analog: "similar past days from your history", "open-meteo": "Open-Meteo weather model (more weight for later days)" }[x] || x)).join(" + ")
      : "computed on the ESP8266 from its own sensors";
    note.textContent = `${server ? "Blended: " : ""}${method}. ${when ? "Updated " + ago(when) + ". " : ""}${f.history_hours != null ? f.history_hours + " h of station history. " : ""}Tap a day for details.`;
  }

  // ================================================================ history charts
  function lineChart(host, metric, rows, from, to) {
    host.replaceChildren();
    const box = el("div", "chart");
    const h3 = el("h3");
    const key = el("i"); key.style.background = metric.color;
    const pts = rows.filter((r) => num(r[metric.key])).map((r) => ({ ts: r.ts, v: r[metric.key] }));
    h3.append(key, document.createTextNode(metric.title + " (" + metric.unit + ")"));
    if (pts.length) {
      const vs = pts.map((p) => p.v);
      h3.append(el("b", null, `${fmt(Math.min(...vs), metric.dec)} – ${fmt(Math.max(...vs), metric.dec)}`));
    }
    box.append(h3);
    host.append(box);
    const W = Math.max(280, host.clientWidth || 480), H = 190, m = { l: 44, r: 52, t: 10, b: 24 };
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
      s("text", { x: m.l - 8, y: Y(v) + 4, "text-anchor": "end" }, ax).textContent = compact(v);
    });
    const spanH = (to - from) / 3600, stepH = spanH <= 26 ? 6 : spanH <= 80 ? 12 : spanH <= 200 ? 24 : spanH <= 800 ? 24 * 7 : 24 * 14;
    const tzOff = -new Date().getTimezoneOffset() * 60;
    for (let tk = Math.ceil((from + tzOff) / (stepH * 3600)) * stepH * 3600 - tzOff; tk < to; tk += stepH * 3600) {
      const d = new Date(tk * 1000);
      s("text", { x: X(tk), y: H - 6, "text-anchor": "middle" }, ax).textContent =
        stepH < 24 ? (d.getHours() === 0 ? d.toLocaleDateString(undefined, { weekday: "short" }) : hourLabel(tk)) : d.toLocaleDateString(undefined, { day: "numeric", month: "short" });
    }
    const gaps = pts.slice(1).map((p, i) => p.ts - pts[i].ts).sort((a, b) => a - b);
    const typical = gaps.length ? gaps[Math.floor(gaps.length / 2)] : 3600;
    const segs = [[]];
    pts.forEach((p, i) => { if (i && p.ts - pts[i - 1].ts > Math.max(3 * typical, 1800)) segs.push([]); segs[segs.length - 1].push(p); });
    const base = Y(yt.lo);
    segs.forEach((seg) => {
      if (!seg.length) return;
      const xy = seg.map((p) => ({ x: X(p.ts), y: Y(p.v) }));
      const d = smooth(xy);
      s("path", { d: `${d}L${xy[xy.length - 1].x},${base}L${xy[0].x},${base}Z`, fill: `url(#${gid})` }, svg);
      s("path", { class: "series", d, stroke: metric.color }, svg);
    });
    const last = pts[pts.length - 1];
    s("circle", { class: "dot", cx: X(last.ts), cy: Y(last.v), r: 4.5, fill: metric.color }, svg);
    s("text", { x: X(last.ts) + 9, y: Y(last.v) + 4, fill: "#fff", "font-size": 12, "font-weight": 600 }, svg).textContent = fmt(last.v, metric.dec);

    const hair = s("line", { class: "hair", y1: m.t, y2: H - m.b, visibility: "hidden" }, svg);
    const hd = s("circle", { class: "dot", r: 4.5, fill: metric.color, visibility: "hidden" }, svg);
    const hit = s("rect", { x: m.l, y: 0, width: W - m.l - m.r, height: H, fill: "transparent", tabindex: 0 }, svg);
    const near = (cx) => {
      const r = svg.getBoundingClientRect(), ts = from + (((cx - r.left) / r.width) * W - m.l) / (W - m.l - m.r) * (to - from);
      let a = 0, b = pts.length - 1;
      while (b - a > 1) { const k = (a + b) >> 1; if (pts[k].ts < ts) a = k; else b = k; }
      return Math.abs(pts[a].ts - ts) < Math.abs(pts[b].ts - ts) ? pts[a] : pts[b];
    };
    const show = (p, x, y) => {
      for (const [n, v] of [["x1", X(p.ts)], ["x2", X(p.ts)]]) hair.setAttribute(n, v);
      hair.setAttribute("visibility", "visible");
      hd.setAttribute("cx", X(p.ts)); hd.setAttribute("cy", Y(p.v)); hd.setAttribute("visibility", "visible");
      showTip(x, y, [tipRow(metric.color, fmt(p.v, metric.dec) + " " + metric.unit), el("div", "k", new Date(p.ts * 1000).toLocaleString(undefined, { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" }))]);
    };
    const hide = () => { hair.setAttribute("visibility", "hidden"); hd.setAttribute("visibility", "hidden"); hideTip(); };
    hit.addEventListener("pointermove", (e) => show(near(e.clientX), e.clientX, e.clientY));
    hit.addEventListener("pointerleave", hide);
    hit.addEventListener("focus", () => { const r = svg.getBoundingClientRect(); show(last, r.right - 60, r.top + 20); });
    hit.addEventListener("blur", hide);
  }
  function renderCharts() {
    const host = $("charts");
    host.classList.remove("loading");
    host.replaceChildren();
    const cells = METRICS.map(() => host.appendChild(el("div")));
    METRICS.forEach((mt, i) => lineChart(cells[i], mt, state.hist.rows, state.hist.from, state.hist.to));
    renderTable();
  }
  function renderTable() {
    const wrap = $("tableWrap");
    wrap.hidden = !state.table;
    $("tableToggle").setAttribute("aria-pressed", String(state.table));
    if (!state.table || !state.hist) return;
    const tbl = el("table"), hr = el("tr");
    ["Time", ...METRICS.map((m) => `${m.title} (${m.unit})`)].forEach((h) => hr.append(el("th", null, h)));
    const thead = el("thead"); thead.append(hr); tbl.append(thead);
    const tb = el("tbody");
    state.hist.rows.slice().reverse().forEach((r) => {
      const tr = el("tr");
      tr.append(el("td", null, new Date(r.ts * 1000).toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" })),
        ...METRICS.map((m) => el("td", null, fmt(r[m.key], m.dec))));
      tb.append(tr);
    });
    tbl.append(tb);
    wrap.replaceChildren(tbl);
  }

  // ================================================================ data
  let devices = [];
  function renderLive() {
    const live = $("live"), d = state.dev;
    const fresh = d && Date.now() / 1000 - d.last_seen < 15 * 60;
    live.className = "live " + (d ? (fresh ? "ok" : "stale") : "");
    live.querySelector("span").textContent = d ? (fresh ? "Live · " : "Last seen ") + ago(d.last_seen) : "no station";
  }
  async function loadAll() {
    try {
      devices = await getJSON("/api/devices");
      const sel = $("device");
      sel.replaceChildren(...devices.map((d) => { const o = el("option", null, d.id); o.value = d.id; return o; }));
      if (!devices.length) {
        $("place").textContent = "No stations yet";
        $("cond").textContent = "Waiting for the first upload from your ESP8266…";
        $("temp").textContent = "–";
        renderLive();
        return;
      }
      if (!state.device || !devices.find((d) => d.id === state.device)) state.device = devices[0].id;
      sel.value = state.device;
      state.dev = devices.find((d) => d.id === state.device);
      $("charts").classList.add("loading");
      const id = encodeURIComponent(state.device);
      const [hist, fc, spark] = await Promise.all([
        getJSON(`/api/devices/${id}/readings?hours=${state.hours}`),
        getJSON(`/api/devices/${id}/forecast`),
        getJSON(`/api/devices/${id}/readings?hours=24&bucket=hour`),
      ]);
      Object.assign(state, { hist, fc, spark: spark.rows });
      renderLive(); renderHero(); renderMetrics(); renderHourly(); renderDaily(); renderCharts();
      const f = fc.server;
      $("footInfo").textContent = f && f.location ? `${f.location.name || ""} ${fmt(f.location.lat, 2)}, ${fmt(f.location.lon, 2)} · ${f.timezone}` : (f ? f.timezone : "");
    } catch (e) {
      $("cond").textContent = "Couldn’t load data: " + e.message;
    }
  }
  async function loadHistory() {
    $("charts").classList.add("loading");
    state.hist = await getJSON(`/api/devices/${encodeURIComponent(state.device)}/readings?hours=${state.hours}`);
    renderCharts();
  }

  // ================================================================ events
  function segSelect(group, btn) {
    [...group.children].forEach((b) => { b.classList.toggle("on", b === btn); b.setAttribute("aria-checked", String(b === btn)); });
  }
  $("ranges").addEventListener("click", (e) => {
    const b = e.target.closest("button"); if (!b) return;
    segSelect($("ranges"), b); state.hours = +b.dataset.h; loadHistory();
  });
  $("fcsrc").addEventListener("click", (e) => {
    const b = e.target.closest("button"); if (!b) return;
    segSelect($("fcsrc"), b); state.src = b.dataset.src; renderDaily();
  });
  $("device").addEventListener("change", (e) => { state.device = e.target.value; loadAll(); });
  $("tableToggle").addEventListener("click", () => { state.table = !state.table; renderTable(); });
  let rt;
  addEventListener("resize", () => { clearTimeout(rt); rt = setTimeout(() => state.hist && renderCharts(), 150); });
  // drag-to-scroll the hourly strip with a mouse
  const hs = $("hourlyScroll");
  let drag = null;
  hs.addEventListener("pointerdown", (e) => { if (e.pointerType === "mouse") drag = { x: e.clientX, l: hs.scrollLeft }; });
  addEventListener("pointermove", (e) => { if (drag) hs.scrollLeft = drag.l - (e.clientX - drag.x); });
  addEventListener("pointerup", () => (drag = null));

  initSky();
  loadAll();
  setInterval(loadAll, 5 * 60 * 1000);
  setInterval(renderLive, 30 * 1000);
})();
