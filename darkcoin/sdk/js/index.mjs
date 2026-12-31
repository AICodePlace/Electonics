// DarkCoin SDK for Node.js (18+): take DarkCoin payments on your server and offer "Log in with DarkCoin".
//
//   import { DarkCoin } from "darkcoin";
//   const dc = new DarkCoin({ secretKey: process.env.DARKCOIN_SECRET_KEY, baseUrl: "https://darkcoin.example" });
//   const payment = await dc.createPayment({ amount: 1250, description: "Blue T-shirt", returnUrl: "https://shop.example/thanks" });
//   // redirect the customer to payment.pay_url; when they return, check (await dc.getPayment(id)).status === "succeeded"
//
// Amounts are whole cents of DarkCoin: 1250 = 12.50 DC = 12.50 EUR. Keep the secret key on your server only.
import { createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";

export const VERSION = "1.0.0";

export class DarkCoinError extends Error {
  /** An error answer from DarkCoin: .status (HTTP), .code (e.g. "invalid_amount", "insufficient_funds"). */
  constructor(status, code, message) {
    super(code ? `${code}: ${message}` : message);
    this.name = "DarkCoinError";
    this.status = status;
    this.code = code;
  }
}

export class SignatureError extends Error {
  constructor(message) { super(message); this.name = "SignatureError"; }
}

/** "12.50" -> 1250. Pass strings for money, not floats. */
export function toCents(amount) {
  const m = /^(\d+)(?:[.,](\d{1,2}))?$/.exec(String(amount).trim());
  if (!m) throw new Error(`Not an amount with at most 2 decimals: ${amount}`);
  const cents = Number(m[1]) * 100 + Number((m[2] || "0").padEnd(2, "0"));
  if (cents <= 0) throw new Error("Amount must be above 0");
  return cents;
}

/** 1250 -> "12.50" */
export function fmt(cents) {
  return `${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, "0")}`;
}

const b64url = (buf) => buf.toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

/** A random value for the sign-in link's state (check it when the customer comes back). */
export function newState() { return b64url(randomBytes(24)); }

/** { verifier, challenge } for sign-in without the client secret. */
export function pkcePair() {
  const verifier = b64url(randomBytes(48));
  return { verifier, challenge: b64url(createHash("sha256").update(verifier).digest()) };
}

/**
 * Checks a webhook's DarkCoin-Signature header and returns the event. Pass the RAW body (Buffer or string),
 * exactly as received: parsing and re-serialising JSON changes it. Throws SignatureError if it does not match.
 */
export function constructEvent(rawBody, signatureHeader, webhookSecret, toleranceSeconds = 300) {
  const body = Buffer.isBuffer(rawBody) ? rawBody : Buffer.from(String(rawBody));
  const parts = Object.fromEntries(String(signatureHeader || "").split(",").map((kv) => kv.split("=", 2)));
  const t = Number(parts.t);
  if (!Number.isInteger(t) || !parts.v1) throw new SignatureError("Malformed DarkCoin-Signature header");
  const expected = createHmac("sha256", webhookSecret).update(`${t}.`).update(body).digest("hex");
  const a = Buffer.from(expected), b = Buffer.from(parts.v1);
  if (a.length !== b.length || !timingSafeEqual(a, b)) throw new SignatureError("Signature does not match");
  if (Math.abs(Date.now() / 1000 - t) > toleranceSeconds) throw new SignatureError("Signature is too old");
  return JSON.parse(body.toString("utf8"));
}

export class DarkCoin {
  constructor({ secretKey, baseUrl = "http://localhost:8000", clientId, timeoutMs = 20000 } = {}) {
    this.secretKey = secretKey;
    this.clientId = clientId;
    this.baseUrl = baseUrl.replace(/\/+$/, "");
    this.timeoutMs = timeoutMs;
  }

  async #request(method, path, { json, form, token, headers = {} } = {}) {
    const h = { Accept: "application/json", "User-Agent": `darkcoin-node/${VERSION}`, ...headers };
    const auth = token === undefined ? this.secretKey : token;
    if (auth) h.Authorization = `Bearer ${auth}`;
    let body;
    if (form) { body = new URLSearchParams(form).toString(); h["Content-Type"] = "application/x-www-form-urlencoded"; }
    else if (json !== undefined) { body = JSON.stringify(json); h["Content-Type"] = "application/json"; }
    const res = await fetch(this.baseUrl + path, { method, headers: h, body, signal: AbortSignal.timeout(this.timeoutMs), redirect: "error" });
    const text = await res.text();
    let data;
    try { data = text ? JSON.parse(text) : {}; } catch { throw new DarkCoinError(res.status, "http_error", text.slice(0, 200)); }
    if (!res.ok) {
      if (data.error && typeof data.error === "object") throw new DarkCoinError(res.status, data.error.code, data.error.message);
      throw new DarkCoinError(res.status, String(data.error || "http_error"), String(data.error_description || ""));
    }
    return data;
  }

  #needSecret() { if (!this.secretKey) throw new Error("This call needs your secret key: new DarkCoin({ secretKey })"); }

  /**
   * Creates a payment; send the customer to its pay_url.
   * amount: whole cents. returnUrl/cancelUrl: on your registered site (DarkCoin adds ?darkcoin_payment=<id>).
   * customer: a "usr_..." id from me(), so only that person can pay. idempotencyKey: e.g. your order number.
   */
  async createPayment({ amount, description, returnUrl, cancelUrl, orderRef, metadata, customer, idempotencyKey }) {
    this.#needSecret();
    const json = { amount, description, return_url: returnUrl };
    if (cancelUrl) json.cancel_url = cancelUrl;
    if (orderRef) json.order_ref = orderRef;
    if (metadata) json.metadata = metadata;
    if (customer) json.customer = customer;
    return this.#request("POST", "/api/v1/payments", { json, headers: idempotencyKey ? { "Idempotency-Key": idempotencyKey } : {} });
  }

  /** The payment as it is now: check status === "succeeded" (and the amount) before you ship. */
  async getPayment(id) { this.#needSecret(); return this.#request("GET", `/api/v1/payments/${encodeURIComponent(id)}`); }

  async listPayments({ limit = 20, status } = {}) {
    this.#needSecret();
    const q = new URLSearchParams({ limit: String(limit), ...(status ? { status } : {}) });
    return (await this.#request("GET", `/api/v1/payments?${q}`)).data;
  }

  async cancelPayment(id) { this.#needSecret(); return this.#request("POST", `/api/v1/payments/${encodeURIComponent(id)}/cancel`); }

  /** Gives money back to the payer from your balance: all that is left, or `amount` cents. */
  async refund(id, { amount, reason } = {}) {
    this.#needSecret();
    const json = {};
    if (amount !== undefined) json.amount = amount;
    if (reason) json.reason = reason;
    return this.#request("POST", `/api/v1/payments/${encodeURIComponent(id)}/refunds`, { json });
  }

  async balance() { this.#needSecret(); return this.#request("GET", "/api/v1/balance"); }

  /** The link for a "Log in with DarkCoin" button. Scopes: profile, email, balance. */
  authorizeUrl({ redirectUri, state, scope = "profile", codeChallenge }) {
    if (!this.clientId) throw new Error("Sign-in needs your client id: new DarkCoin({ clientId })");
    const q = new URLSearchParams({ response_type: "code", client_id: this.clientId, redirect_uri: redirectUri, scope, state });
    if (codeChallenge) { q.set("code_challenge", codeChallenge); q.set("code_challenge_method", "S256"); }
    return `${this.baseUrl}/oauth/authorize?${q}`;
  }

  /** Turns the ?code= DarkCoin sent back into { access_token, expires_in, scope }. */
  async exchangeCode({ code, redirectUri, codeVerifier }) {
    const form = { grant_type: "authorization_code", code, redirect_uri: redirectUri, client_id: this.clientId || "" };
    if (codeVerifier) form.code_verifier = codeVerifier;
    else { this.#needSecret(); form.client_secret = this.secretKey; }
    return this.#request("POST", "/oauth/token", { form, token: null });
  }

  /** Who signed in: { id: "usr_...", name, email?, balance? }. */
  async me(accessToken) { return this.#request("GET", "/api/v1/me", { token: accessToken }); }
}
