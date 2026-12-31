// Real-browser part of the end-to-end test: the Node shop's "Pay with DarkCoin" button (browser.js) and sign-in.
import { createRequire } from "node:module";
const { chromium } = createRequire(import.meta.url)("playwright"); // the globally installed Playwright (NODE_PATH)

const { DC_URL, SHOP_URL, EMAIL, PASSWORD } = process.env;
const browser = await chromium.launch();
const page = await browser.newPage();
const step = (s) => console.log("·", s);
try {
  await page.goto(`${DC_URL}/login`);
  await page.fill("input[name=email]", EMAIL);
  await page.fill("input[name=password]", PASSWORD);
  await Promise.all([page.waitForURL(/\/wallet/), page.click("form[action='/login'] button")]);
  step("signed in to DarkCoin");

  await page.goto(SHOP_URL);
  await Promise.all([page.waitForURL(/\/oauth\/authorize/), page.click("text=Log in with DarkCoin")]);
  await Promise.all([page.waitForURL(SHOP_URL + "/"), page.click("button[value=allow]")]);
  if (!(await page.textContent("body")).includes("Signed in with DarkCoin as")) throw new Error("shop sign-in failed");
  step("Log in with DarkCoin on the shop");

  await Promise.all([page.waitForURL(/\/pay\/pay_/), page.click("button.pay[data-sku=cap]")]);
  if (!(await page.textContent("body")).includes("15.00")) throw new Error("pay page does not show 15.00");
  step("pay button opened the DarkCoin pay page");
  await Promise.all([page.waitForURL(/\/done\?/), page.click("button:has-text('Pay 15.00')")]);
  const text = await page.textContent("body");
  if (!/is\s+paid/.test(text)) throw new Error("shop did not confirm: " + text.slice(0, 300));
  step("paid and back on the shop: " + text.match(/Order \S+/)[0]);
} catch (e) {
  console.error("FAILED:", e.message, "at", page.url());
  process.exitCode = 1;
} finally {
  await browser.close();
}
