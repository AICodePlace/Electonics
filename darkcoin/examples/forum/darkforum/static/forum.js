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
      if (b && b.hasAttribute("data-once") && !e.defaultPrevented) setTimeout(function () { b.disabled = true; b.textContent = "Sending…"; }, 0);
    });
  });

  // ---- photo previews before posting
  document.querySelectorAll("input[data-preview]").forEach(function (input) {
    var box = input.closest("form").querySelector(".preview");
    input.addEventListener("change", function () {
      box.innerHTML = "";
      var files = Array.prototype.slice.call(input.files);
      if (files.length > 6) { box.textContent = "Choose at most 6 photos."; input.value = ""; return; }
      files.forEach(function (f) {
        if (f.size > 8 * 1024 * 1024) { var w = document.createElement("span"); w.className = "warn"; w.textContent = f.name + " is over 8 MB"; box.appendChild(w); return; }
        var img = document.createElement("img"); img.alt = f.name; img.src = URL.createObjectURL(f); box.appendChild(img);
      });
    });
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
