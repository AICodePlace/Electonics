// PageKeeper desktop bridge shim.
//
// The web UI (app.js) expects an Android-style window.Native object whose methods
// are SYNCHRONOUS and return JSON strings. On the desktop we back that with a tiny
// local HTTP API (same-origin, 127.0.0.1) and synchronous XHR, so app.js runs
// completely unchanged — exactly the same UI as the phone.
(function () {
  "use strict";

  function call(method, path, body) {
    var x = new XMLHttpRequest();
    // Synchronous on purpose: the Android JavascriptInterface these methods stand in
    // for is synchronous too. All calls are to localhost, so they return immediately.
    x.open(method, path, false);
    if (body !== undefined) {
      x.setRequestHeader("Content-Type", "application/json");
      x.send(JSON.stringify(body));
    } else {
      x.send();
    }
    return x.responseText;
  }

  var get = function (path) { return call("GET", path, undefined); };
  var post = function (path, body) { return call("POST", path, body || {}); };
  var q = function (s) { return encodeURIComponent(s == null ? "" : String(s)); };

  window.Native = {
    // value-returning (app.js JSON.parses these)
    list: function () { return get("/api/list"); },
    search: function (query) { return get("/api/search?q=" + q(query)); },
    read: function (id) { return get("/api/read?id=" + q(id)); },
    version: function () { return get("/api/version"); },

    // fire-and-forget mutations
    remove: function (id) { post("/api/remove", { id: id }); },
    retry: function (id) { post("/api/retry", { id: id }); },
    resume: function (id) { post("/api/resume", { id: id }); },
    pause: function (id) { post("/api/pause", { id: id }); },
    star: function (id, on) { post("/api/star", { id: id, on: !!on }); return on; },
    setGroup: function (id, group) { post("/api/setGroup", { id: id, group: group || "" }); },
    setTitle: function (id, title) { post("/api/setTitle", { id: id, title: title }); },
    setPos: function (id, pos) { post("/api/setPos", { id: id, pos: pos }); },
    setTags: function (id, tagsJson) { post("/api/setTags", { id: id, tags: tagsJson }); },
    setRead: function (id, read) { post("/api/setRead", { id: id, read: !!read }); },
    setBookmark: function (id, fraction) { post("/api/setBookmark", { id: id, fraction: fraction }); },
    setRating: function (id, rating) { post("/api/setRating", { id: id, rating: rating }); },
    saveUrl: function (url) { post("/api/saveUrl", { url: url }); },
    openOriginal: function (url) { post("/api/openExternal", { url: url }); },
    share: function (url, title) { post("/api/share", { url: url, title: title }); },
  };

  // Desktop-only: a small, unobtrusive link to the Sync & backup page (import/export).
  // The phone uses the OS share sheet for this; on the desktop we add a tiny affordance.
  function addSyncButton() {
    if (document.getElementById("pk-sync-btn")) return;
    var a = document.createElement("a");
    a.id = "pk-sync-btn";
    a.href = "/manage";
    a.title = "Sync & backup (import / export)";
    a.textContent = "⇅ Sync";
    a.style.cssText = [
      "position:fixed", "left:14px", "bottom:14px", "z-index:9999",
      "background:#1e293cE6", "color:#cfe0ff", "border:1px solid #2d3d59",
      "border-radius:20px", "padding:8px 14px", "font:600 13px/1 Inter,Ubuntu,sans-serif",
      "text-decoration:none", "box-shadow:0 4px 14px #0007", "backdrop-filter:blur(4px)",
    ].join(";");
    document.body.appendChild(a);
  }
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", addSyncButton);
  } else {
    addSyncButton();
  }
})();
