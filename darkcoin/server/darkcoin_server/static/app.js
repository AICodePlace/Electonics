// Small helpers for the DarkCoin pages: copy buttons, quick amounts, the live payee check and one-click guards.
(function () {
  "use strict";
  var csrf = (document.querySelector('meta[name="csrf"]') || {}).content || "";
  var $ = function (id) { return document.getElementById(id); };

  // ---- light / dark / auto (follows the device)
  var media = matchMedia("(prefers-color-scheme: dark)");
  function applyTheme(choice) {
    var dark = choice === "dark" || (choice === "system" && media.matches);
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    document.querySelectorAll("[data-theme-set]").forEach(function (b) { b.classList.toggle("on", b.dataset.themeSet === choice); });
    var names = { light: "Light", dark: "Dark", system: "Auto" };
    document.querySelectorAll("[data-theme-cycle]").forEach(function (b) {
      b.textContent = (dark ? "\u263E " : "\u2600 ") + names[choice];
      b.setAttribute("aria-label", "Theme: " + names[choice] + ". Tap to change.");
    });
  }
  var themeChoice = localStorage.getItem("dc-theme") || "system";
  applyTheme(themeChoice);
  media.addEventListener("change", function () { applyTheme(themeChoice); });
  document.addEventListener("click", function (e) {
    var b = e.target.closest("[data-theme-set]");
    var c = e.target.closest("[data-theme-cycle]");
    if (c) b = { dataset: { themeSet: { light: "dark", dark: "system", system: "light" }[themeChoice] } };
    if (b) { themeChoice = b.dataset.themeSet; localStorage.setItem("dc-theme", themeChoice); applyTheme(themeChoice); }
  });

  document.addEventListener("click", function (e) {
    var t = e.target.closest("[data-copy]");
    if (t) {
      navigator.clipboard.writeText(t.dataset.copy.replace(/\s/g, "")).then(function () {
        var old = t.textContent; t.textContent = "Copied"; setTimeout(function () { t.textContent = old; }, 1500);
      });
    }
    var f = e.target.closest("[data-fill]");
    if (f) { e.preventDefault(); var i = $(f.dataset.fill); i.value = f.dataset.value; i.focus(); }
    var p = e.target.closest("[data-payee-number]");
    if (p) { e.preventDefault(); $("number").value = p.dataset.payeeNumber; $("name").value = p.dataset.payeeName; check(); $("amount").focus(); }
  });

  // Forms that change something you can't take back ask first (signing a device out).
  document.querySelectorAll("form[data-confirm]").forEach(function (form) {
    form.addEventListener("submit", function (e) { if (!confirm(form.dataset.confirm)) e.preventDefault(); });
  });

  // A confirm button submits once: a double click cannot send twice (the server also refuses a second confirm).
  document.querySelectorAll("form").forEach(function (form) {
    form.addEventListener("submit", function (e) {
      var b = e.submitter;
      if (b && b.hasAttribute("data-once")) {
        setTimeout(function () { b.disabled = true; b.textContent = "Sending…"; }, 0);
      }
    });
  });

  // ---- transfer form
  var number = $("number"), name = $("name"), amount = $("amount");
  if (!number) return;
  var box = $("payee"), timer = null, seq = 0;

  function show(kind, title, detail, initial) {
    box.className = "payee show " + kind;
    $("payee-t").textContent = title; $("payee-d").textContent = detail || ""; $("payee-av").textContent = initial || "!";
  }

  function formatNumber() {
    var raw = number.value.replace(/[\s-]/g, "").toUpperCase();
    var parts = [raw.slice(0, 4), raw.slice(4, 8), raw.slice(8, 12)].filter(Boolean);
    var pos = number.selectionStart === number.value.length;
    number.value = parts.join(" ");
    if (pos) number.selectionStart = number.selectionEnd = number.value.length;
  }

  function check() {
    var raw = number.value.replace(/\s/g, "");
    if (raw.length < 12) { box.className = "payee"; return; }
    var mine = ++seq;
    fetch("/transfer/check", {
      method: "POST", credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
      body: JSON.stringify({ number: number.value, name: name.value }),
    }).then(function (r) { return r.json(); }).then(function (d) {
      if (mine !== seq) return;   // an older answer arriving late
      number.classList.toggle("bad", !d.ok && d.field === "number");
      if (!d.ok) {
        if (d.field === "name") show("", "Account found: " + d.number, "Now enter the account holder's name so we can check it.", "?");
        else show("err", d.error, "", "!");
        return;
      }
      var paid = d.times_paid ? "You have paid this account " + d.times_paid + "× (last " + d.last_paid + ")." : "You have not paid this account before.";
      var since = "Member since " + d.member_since + ". ";
      if (d.check === "match") show("match", "✓ " + d.holder + " · name matches", since + paid, d.holder[0]);
      else if (d.check === "close") show("close", "Close match: the account is held by " + d.holder, "Check this is who you mean to pay. " + since + paid, d.holder[0]);
      else show("none", "Name does not match (" + d.holder + ")", "Check the name and the number with the person you are paying. " + paid, "!");
    }).catch(function () { box.className = "payee"; });
  }

  function later() { clearTimeout(timer); timer = setTimeout(check, 450); }
  number.addEventListener("input", function () { formatNumber(); later(); });
  name.addEventListener("input", later);
  if (number.value) check();

  amount.addEventListener("input", function () {
    var bal = Number(amount.dataset.balance), v = Math.round(parseFloat(amount.value.replace(",", ".")) * 100);
    var hint = $("amount-hint");
    var fmt = function (c) { return (c / 100).toLocaleString("en", { minimumFractionDigits: 2, maximumFractionDigits: 2 }); };
    if (!v || v <= 0) { hint.innerHTML = "Available: <b>" + fmt(bal) + "</b>"; amount.classList.remove("bad"); return; }
    amount.classList.toggle("bad", v > bal);
    hint.textContent = v > bal ? "That is more than your balance (" + fmt(bal) + ")." : "Balance after: " + fmt(bal - v);
  });
})();
