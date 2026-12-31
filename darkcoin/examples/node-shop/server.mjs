// A sample shop that takes DarkCoin, using the Node SDK and the browser pay button. No dependencies:
//
//   DARKCOIN_URL=http://127.0.0.1:8000 DARKCOIN_SECRET_KEY=dc_sk_... DARKCOIN_CLIENT_ID=dc_app_... \
//   DARKCOIN_WEBHOOK_SECRET=whsec_... SHOP_URL=http://localhost:8002 PORT=8002 node server.mjs
//
// Register it on DarkCoin with the return address http://localhost:8002/callback and webhook http://localhost:8002/webhook.
import { createServer } from "node:http";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { DarkCoin, DarkCoinError, SignatureError, constructEvent, fmt, newState } from "../../sdk/js/index.mjs";

const SHOP_URL = (process.env.SHOP_URL || "http://localhost:8002").replace(/\/+$/, "");
const PORT = Number(process.env.PORT || 8002);
const dc = new DarkCoin({ secretKey: process.env.DARKCOIN_SECRET_KEY, clientId: process.env.DARKCOIN_CLIENT_ID,
                          baseUrl: process.env.DARKCOIN_URL || "http://127.0.0.1:8000" });
const BROWSER_JS = readFileSync(new URL("../../sdk/js/browser.js", import.meta.url));
const PRODUCTS = { hoodie: ["Dark hoodie", 3500], cap: ["Cap", 1500] };
const orders = new Map();    // a real shop keeps these in its database
const sessions = new Map();  // cookie id -> { state, user }

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

function session(req, res) {
  let sid = /(?:^|;\s*)node_sid=([\w-]+)/.exec(req.headers.cookie || "")?.[1];
  if (!sid || !sessions.has(sid)) { sid = randomBytes(16).toString("base64url"); sessions.set(sid, {}); }
  res.setHeader("Set-Cookie", `node_sid=${sid}; HttpOnly; SameSite=Lax; Path=/`);
  return sessions.get(sid);
}

function page(res, body) {
  res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
  res.end(`<!doctype html><meta charset=utf-8><title>Node Shop</title>
<style>body{font:16px system-ui;max-width:720px;margin:30px auto;padding:0 16px}.p{border:1px solid #ddd;border-radius:10px;padding:14px;margin:10px 0}
button,a.b{background:#6d28d9;color:#fff;border:0;border-radius:8px;padding:9px 14px;text-decoration:none;cursor:pointer}</style>
<h1><a href="/" style="color:inherit;text-decoration:none">Node Shop</a></h1>${body}`);
}

const redirect = (res, url) => { res.writeHead(303, { Location: url }); res.end(); };
const json = (res, status, data) => { res.writeHead(status, { "Content-Type": "application/json" }); res.end(JSON.stringify(data)); };
const readBody = (req) => new Promise((ok, fail) => { const c = []; req.on("data", (d) => c.push(d)); req.on("end", () => ok(Buffer.concat(c))); req.on("error", fail); });

/** Marks an order paid only if DarkCoin says this payment succeeded, for this order and the full amount. */
function markPaid(orderId, p, how) {
  const o = orders.get(orderId);
  if (o && ["succeeded", "refunded"].includes(p.status) && p.amount === o.amount && p.order_ref === orderId && o.status === "unpaid") {
    Object.assign(o, { status: "paid", payment: p.id, confirmedBy: how });
  }
}

createServer(async (req, res) => {
  const url = new URL(req.url, SHOP_URL);
  const s = session(req, res);
  try {
    if (req.method === "GET" && url.pathname === "/") {
      const who = s.user ? `<p>Signed in with DarkCoin as <b>${esc(s.user.name)}</b>.</p>` : `<p><a class=b href="/login">Log in with DarkCoin</a></p>`;
      const items = Object.entries(PRODUCTS).map(([sku, [name, price]]) =>
        `<div class=p><b>${esc(name)}</b> · ${fmt(price)} DC <button style="float:right" class="pay" data-sku="${sku}">Pay with DarkCoin</button></div>`).join("");
      return page(res, `${who}${items}<p><a href="/orders">Orders</a></p>
<script src="/darkcoin-browser.js"></script>
<script>document.querySelectorAll("button.pay").forEach(b => DarkCoin.payButton(b, { createUrl: "/checkout", body: { sku: b.dataset.sku } }));</script>`);
    }
    if (req.method === "GET" && url.pathname === "/darkcoin-browser.js") {
      res.writeHead(200, { "Content-Type": "text/javascript" });
      return res.end(BROWSER_JS);
    }
    if (req.method === "GET" && url.pathname === "/login") {
      s.state = newState();
      return redirect(res, dc.authorizeUrl({ redirectUri: `${SHOP_URL}/callback`, state: s.state, scope: "profile" }));
    }
    if (req.method === "GET" && url.pathname === "/callback") {
      const state = s.state; delete s.state;
      if (url.searchParams.get("error") || !url.searchParams.get("code") || url.searchParams.get("state") !== state) {
        return page(res, "<p>Sign-in was cancelled or expired. <a href='/'>Back</a></p>");
      }
      const tok = await dc.exchangeCode({ code: url.searchParams.get("code"), redirectUri: `${SHOP_URL}/callback` });
      s.user = await dc.me(tok.access_token);
      return redirect(res, "/");
    }
    if (req.method === "POST" && url.pathname === "/checkout") {  // called by the pay button
      const { sku } = JSON.parse((await readBody(req)).toString() || "{}");
      if (!PRODUCTS[sku]) return json(res, 400, { error: "Unknown product" });
      const [name, price] = PRODUCTS[sku];
      const orderId = "ord_" + randomBytes(6).toString("hex");
      orders.set(orderId, { id: orderId, item: name, amount: price, status: "unpaid" });
      const p = await dc.createPayment({ amount: price, description: name, orderRef: orderId, idempotencyKey: orderId,
        returnUrl: `${SHOP_URL}/done?order=${orderId}`, cancelUrl: `${SHOP_URL}/?cancelled=${orderId}`, customer: s.user?.id });
      return json(res, 200, { pay_url: p.pay_url });
    }
    if (req.method === "GET" && url.pathname === "/done") {
      const orderId = url.searchParams.get("order");
      let p;
      try { p = await dc.getPayment(url.searchParams.get("darkcoin_payment") || ""); }  // never trust the link alone
      catch (e) { if (e instanceof DarkCoinError) return page(res, "<p>Unknown payment.</p>"); throw e; }
      markPaid(orderId, p, "return page");
      const o = orders.get(orderId);
      return page(res, o?.status === "paid" ? `<p>Thank you! Order <b>${esc(orderId)}</b> (${esc(o.item)}) is <b>paid</b>.</p>`
                                            : `<p>Order ${esc(orderId)} is not paid (payment ${esc(p.status)}).</p>`);
    }
    if (req.method === "POST" && url.pathname === "/webhook") {
      let event;
      try { event = constructEvent(await readBody(req), req.headers["darkcoin-signature"], process.env.DARKCOIN_WEBHOOK_SECRET || ""); }
      catch (e) { if (e instanceof SignatureError) return json(res, 400, { error: "bad signature" }); throw e; }
      const p = event.data;
      if (event.type === "payment.succeeded") markPaid(p.order_ref, p, "webhook");
      if (event.type === "payment.refunded" && orders.has(p.order_ref)) orders.get(p.order_ref).status = p.status === "refunded" ? "refunded" : "partly refunded";
      return json(res, 200, { ok: true });
    }
    if (req.method === "GET" && url.pathname === "/orders.json") return json(res, 200, [...orders.values()]);
    if (req.method === "GET" && url.pathname === "/orders") {
      const rows = [...orders.values()].map((o) => `<div class=p>${o.id} · ${esc(o.item)} · ${fmt(o.amount)} DC · <b>${o.status}</b></div>`).join("");
      return page(res, rows || "<p>No orders yet.</p>");
    }
    res.writeHead(404); res.end("Not found");
  } catch (e) {
    console.error(e);
    res.writeHead(500); res.end("Something went wrong");
  }
}).listen(PORT, () => console.log(`Node shop on ${SHOP_URL}`));
