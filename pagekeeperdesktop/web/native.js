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
    readSource: function (id) { return get("/api/readSource?id=" + q(id)); },
    version: function () { return get("/api/version"); },

    // fire-and-forget mutations
    remove: function (id) { post("/api/remove", { id: id }); },
    retry: function (id) { post("/api/retry", { id: id }); },
    resume: function (id) { post("/api/resume", { id: id }); },
    pause: function (id) { post("/api/pause", { id: id }); },
    markDone: function (id) { post("/api/markDone", { id: id }); },
    star: function (id, on) { post("/api/star", { id: id, on: !!on }); return on; },
    setGroup: function (id, group) { post("/api/setGroup", { id: id, group: group || "" }); },
    setTitle: function (id, title) { post("/api/setTitle", { id: id, title: title }); },
    setPos: function (id, pos) { post("/api/setPos", { id: id, pos: pos }); },
    setTags: function (id, tagsJson) { post("/api/setTags", { id: id, tags: tagsJson }); },
    setRead: function (id, read) { post("/api/setRead", { id: id, read: !!read }); },
    setBookmark: function (id, fraction) { post("/api/setBookmark", { id: id, fraction: fraction }); },
    setRating: function (id, rating) { post("/api/setRating", { id: id, rating: rating }); },
    saveUrl: function (url) { post("/api/saveUrl", { url: url }); },
    addText: function (title, html, text, md) { post("/api/addText", { title: title, html: html, text: text, md: !!md }); },
    updateText: function (id, title, html, text, md) { post("/api/updateText", { id: id, title: title, html: html, text: text, md: !!md }); },
    openOriginal: function (url) { post("/api/openExternal", { url: url }); },
    share: function (url, title) { post("/api/share", { url: url, title: title }); },

    // Backup & sync (the "Backup & sync" settings sheet calls these).
    exportLibrary: function () {
      // trigger a download of the whole library as a .zip
      var a = document.createElement("a");
      a.href = "/api/export"; a.download = "pagekeeper-backup.zip";
      document.body.appendChild(a); a.click(); a.remove();
    },
    importLibrary: function () {
      // pick a .zip and upload its bytes to the backend
      var inp = document.createElement("input");
      inp.type = "file"; inp.accept = ".zip"; inp.style.display = "none";
      inp.addEventListener("change", function () {
        var f = inp.files && inp.files[0];
        if (!f) return;
        var x = new XMLHttpRequest();
        x.open("POST", "/api/import", true);
        x.onload = function () {
          try {
            var d = JSON.parse(x.responseText);
            window.alert("Imported " + (d.added || 0) + " page(s).");
          } catch (e) {}
          if (window.App && window.App.reload) window.App.reload();
        };
        x.send(f);
        inp.remove();
      });
      document.body.appendChild(inp); inp.click();
    },
    getServer: function () { return get("/api/getServer"); },
    setServer: function (addr) { post("/api/setServer", { addr: addr }); },
    getToken: function () { return get("/api/getToken"); },
    setToken: function (token) { post("/api/setToken", { token: token }); },
    syncNow: function () { post("/api/syncNow", {}); },
    getSyncStatus: function () { return get("/api/getSyncStatus"); },
    openServerView: function () { post("/api/openServerView", {}); },
  };
})();
