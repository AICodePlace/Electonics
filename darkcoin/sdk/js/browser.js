/* DarkCoin for web pages: a "Pay with DarkCoin" button and "Log in with DarkCoin". No dependencies.
 *
 *   <script src="/darkcoin-browser.js"></script>
 *   <button id="pay">Pay with DarkCoin</button>
 *   <script>
 *     DarkCoin.payButton(document.getElementById("pay"), { createUrl: "/checkout/darkcoin", body: { product: "tee" } });
 *   </script>
 *
 * The page never sees your secret key: payButton POSTs to YOUR server (createUrl), which creates the payment with
 * the server SDK and answers {"pay_url": "..."}; the button then sends the customer there.
 */
(function (global) {
  "use strict";

  function b64url(bytes) {
    var s = "";
    for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
    return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }
  function randomString(n) { var a = new Uint8Array(n); crypto.getRandomValues(a); return b64url(a); }
  async function sha256(text) { return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text))); }

  var DarkCoin = {
    /** Turns [button] into a pay button: on click, asks your server for a payment and goes to DarkCoin to pay it. */
    payButton: function (button, options) {
      var opts = options || {};
      button.addEventListener("click", async function (e) {
        e.preventDefault();
        var label = button.textContent;
        button.disabled = true;
        button.textContent = opts.busyLabel || "Opening DarkCoin…";
        try {
          var res = await fetch(opts.createUrl, {
            method: "POST", credentials: "same-origin",
            headers: { "Content-Type": "application/json", Accept: "application/json" },
            body: JSON.stringify(opts.body || {}),
          });
          var data = await res.json();
          if (!res.ok || !data.pay_url) throw new Error(data.error || "Could not start the payment");
          global.location.assign(data.pay_url);
        } catch (err) {
          button.disabled = false;
          button.textContent = label;
          (opts.onError || function (m) { alert(m); })(err.message || String(err));
        }
      });
    },

    /**
     * "Log in with DarkCoin" for pages with no server of their own (PKCE: no secret needed).
     * Sends the visitor to DarkCoin; DarkCoin returns them to redirectUri. On that page call handleLogin().
     */
    login: async function (o) {
      var verifier = randomString(48), state = randomString(16);
      sessionStorage.setItem("darkcoin_pkce", JSON.stringify({ verifier: verifier, state: state }));
      var q = new URLSearchParams({
        response_type: "code", client_id: o.clientId, redirect_uri: o.redirectUri, scope: o.scope || "profile",
        state: state, code_challenge: b64url(await sha256(verifier)), code_challenge_method: "S256",
      });
      global.location.assign(o.baseUrl.replace(/\/+$/, "") + "/oauth/authorize?" + q);
    },

    /** On the redirectUri page: finishes sign-in and returns { token, user }, or null if this is not a sign-in return. */
    handleLogin: async function (o) {
      var params = new URLSearchParams(global.location.search);
      if (params.get("error")) throw new Error("Sign-in " + params.get("error"));
      var code = params.get("code");
      var saved = JSON.parse(sessionStorage.getItem("darkcoin_pkce") || "null");
      if (!code || !saved) return null;
      sessionStorage.removeItem("darkcoin_pkce");
      if (params.get("state") !== saved.state) throw new Error("Sign-in state does not match: start again");
      var base = o.baseUrl.replace(/\/+$/, "");
      var res = await fetch(base + "/oauth/token", {
        method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ grant_type: "authorization_code", code: code, redirect_uri: o.redirectUri,
                                    client_id: o.clientId, code_verifier: saved.verifier }),
      });
      var tok = await res.json();
      if (!res.ok) throw new Error("Sign-in failed: " + (tok.error || res.status));
      var user = await DarkCoin.me(base, tok.access_token);
      global.history.replaceState(null, "", global.location.pathname); // drop ?code= from the address bar
      return { token: tok.access_token, user: user };
    },

    /** Who the token belongs to: { id: "usr_...", name, email?, balance? }. */
    me: async function (baseUrl, token) {
      var res = await fetch(baseUrl.replace(/\/+$/, "") + "/api/v1/me", { headers: { Authorization: "Bearer " + token } });
      var data = await res.json();
      if (!res.ok) throw new Error((data.error && data.error.message) || "Could not read the account");
      return data;
    },
  };

  global.DarkCoin = DarkCoin;
})(typeof window !== "undefined" ? window : this);
