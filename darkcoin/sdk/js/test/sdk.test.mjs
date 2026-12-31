import { test } from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { DarkCoin, SignatureError, constructEvent, fmt, pkcePair, toCents } from "../index.mjs";

test("amounts", () => {
  assert.equal(toCents("12.50"), 1250);
  assert.equal(toCents("12,5"), 1250);
  assert.equal(toCents("3"), 300);
  assert.equal(fmt(1250), "12.50");
  assert.equal(fmt(5), "0.05");
  assert.throws(() => toCents("1.234"));
  assert.throws(() => toCents("0"));
});

test("webhook signature", () => {
  const body = JSON.stringify({ id: "evt_1", type: "payment.succeeded" });
  const t = Math.floor(Date.now() / 1000);
  const sig = (ts, b, k = "whsec_x") => `t=${ts},v1=` + createHmac("sha256", k).update(`${ts}.${b}`).digest("hex");
  assert.equal(constructEvent(Buffer.from(body), sig(t, body), "whsec_x").type, "payment.succeeded");
  assert.throws(() => constructEvent(body + " ", sig(t, body), "whsec_x"), SignatureError);
  assert.throws(() => constructEvent(body, sig(t, body, "other"), "whsec_x"), SignatureError);
  assert.throws(() => constructEvent(body, sig(t - 1000, body), "whsec_x"), SignatureError);
  assert.throws(() => constructEvent(body, "nonsense", "whsec_x"), SignatureError);
});

test("authorize url and pkce", () => {
  const { verifier, challenge } = pkcePair();
  assert.ok(verifier.length > 43 && !challenge.includes("="));
  const url = new DarkCoin({ clientId: "dc_app_1", baseUrl: "https://dc.example/" })
    .authorizeUrl({ redirectUri: "https://shop/cb", state: "s1", codeChallenge: challenge });
  assert.ok(url.startsWith("https://dc.example/oauth/authorize?") && url.includes("code_challenge_method=S256"));
});
