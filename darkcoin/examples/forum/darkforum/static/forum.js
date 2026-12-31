(function () {
  "use strict";
  // ---- theme: the ◐ button cycles Light → Dark → Auto
  var media = matchMedia("(prefers-color-scheme: dark)");
  var choice = localStorage.getItem("df-theme") || "system";
  var names = { light: "Light", dark: "Dark", system: "Auto" };
  function apply() {
    var dark = choice === "dark" || (choice === "system" && media.matches);
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    document.querySelectorAll("[data-theme-cycle]").forEach(function (b) { b.title = "Theme: " + names[choice]; b.setAttribute("aria-label", "Theme: " + names[choice]); });
  }
  apply();
  media.addEventListener("change", apply);
  document.addEventListener("click", function (e) {
    if (e.target.closest("[data-theme-cycle]")) {
      choice = { light: "dark", dark: "system", system: "light" }[choice];
      localStorage.setItem("df-theme", choice); apply();
    }
  });

  // ---- confirm before deleting, suspending…
  document.addEventListener("click", function (e) {
    var b = e.target.closest("button[data-confirm]");
    if (b && !confirm(b.dataset.confirm)) e.preventDefault();
  });
  document.querySelectorAll("form[data-confirm]").forEach(function (f) {
    f.addEventListener("submit", function (e) { if (!confirm(f.dataset.confirm)) e.preventDefault(); });
  });
  // ---- post buttons submit once
  document.querySelectorAll("form").forEach(function (f) {
    f.addEventListener("submit", function (e) {
      var b = e.submitter;
      if (b && b.hasAttribute("data-once") && !e.defaultPrevented) setTimeout(function () { b.disabled = true; b.textContent = f.querySelector(".preview .vid") ? "Uploading video…" : "Sending…"; }, 0);
    });
  });

  // ---- previews before posting: photos and GIFs as pictures, videos as a tile; sizes checked here first
  function isVideo(f) { return /^video\//.test(f.type) || /\.(mp4|mov|webm|m4v)$/i.test(f.name); }
  document.querySelectorAll("input[data-preview]").forEach(function (input) {
    var box = input.closest("form").querySelector(".preview");
    input.addEventListener("change", function () {
      box.innerHTML = "";
      var files = Array.prototype.slice.call(input.files), max = +input.dataset.max || 6, maxV = +input.dataset.maxVideos || 0;
      var vids = files.filter(isVideo).length, problem = "";
      if (files.length > max) problem = "Choose at most " + max + " files.";
      else if (vids > maxV) problem = maxV ? "Choose at most " + maxV + " videos." : "Videos can't go here: photos and GIFs only.";
      if (problem) { var p = document.createElement("span"); p.className = "warn"; p.textContent = problem; box.appendChild(p); input.value = ""; return; }
      files.forEach(function (f) {
        var v = isVideo(f), gif = f.type === "image/gif";
        var limit = (v ? +input.dataset.videoMb || 150 : gif ? 20 : 8) * 1024 * 1024;
        if (f.size > limit) { var w = document.createElement("span"); w.className = "warn"; w.textContent = f.name + " is over " + Math.round(limit / 1048576) + " MB"; box.appendChild(w); return; }
        if (v) { var t = document.createElement("span"); t.className = "vid"; t.innerHTML = "<b>▶</b>"; t.appendChild(document.createTextNode(Math.max(1, Math.round(f.size / 1048576)) + " MB")); t.title = f.name; box.appendChild(t); return; }
        var img = document.createElement("img"); img.alt = f.name; img.src = URL.createObjectURL(f); box.appendChild(img);
      });
      if (vids) { var n = document.createElement("span"); n.className = "hint"; n.textContent = "Videos take a moment to upload and process after you post."; box.appendChild(n); }
    });
  });
  // ---- the duration badge on a video goes away once it plays
  document.querySelectorAll(".video video").forEach(function (v) {
    v.addEventListener("play", function () { var d = v.parentNode.querySelector(".dur"); if (d) d.hidden = true; }, { once: true });
  });
  // ---- profile picture: upload as soon as one is chosen
  document.querySelectorAll("input[data-autosubmit]").forEach(function (input) {
    input.addEventListener("change", function () { if (input.files.length) input.form.submit(); });
  });

  // ---- open a photo large
  var lb = document.querySelector(".lightbox");
  document.addEventListener("click", function (e) {
    var a = e.target.closest("a[data-lightbox]");
    if (a && lb) { e.preventDefault(); lb.querySelector("img").src = a.href; lb.hidden = false; }
    else if (lb && !lb.hidden && (e.target === lb || e.target.closest(".close"))) { lb.hidden = true; lb.querySelector("img").src = ""; }
  });
  document.addEventListener("keydown", function (e) { if (e.key === "Escape" && lb) lb.hidden = true; });

  // ---- quote a post into the reply box
  document.addEventListener("click", function (e) {
    var q = e.target.closest("a[data-quote]");
    if (!q) return;
    var ta = document.querySelector("#reply textarea");
    if (!ta) return;
    e.preventDefault();
    var lines = ("@" + q.dataset.quote + " wrote:\n" + q.dataset.body).split("\n").map(function (l) { return "> " + l; }).join("\n");
    ta.value = (ta.value ? ta.value + "\n\n" : "") + lines + "\n\n";
    ta.focus(); ta.scrollIntoView({ block: "center" });
  });
})();
