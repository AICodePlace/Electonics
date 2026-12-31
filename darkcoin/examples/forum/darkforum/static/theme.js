// Applies the saved theme before the page draws (no flash). Light / Dark / Auto (follows the device).
(function () {
  var t = localStorage.getItem("df-theme") || "system";
  var dark = t === "dark" || (t === "system" && matchMedia("(prefers-color-scheme: dark)").matches);
  document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
})();
