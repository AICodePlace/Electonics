# darkcoin (JavaScript)

- **`index.mjs`: Node 18+ servers.** `new DarkCoin({ secretKey, clientId, baseUrl })` with `createPayment`,
  `getPayment`, `listPayments`, `cancelPayment`, `refund`, `balance`, `authorizeUrl`, `exchangeCode`, `me`, plus
  `constructEvent` (webhooks), `pkcePair`, `newState`, `toCents`, `fmt`. Errors throw `DarkCoinError` (`.status`, `.code`).
- **`browser.js`: web pages** (never put your secret key in a page). `DarkCoin.payButton(el, { createUrl, body })`
  POSTs to your server, which answers `{ pay_url }`, then goes to DarkCoin to pay. `DarkCoin.login({...})` and
  `DarkCoin.handleLogin({...})` handle "Log in with DarkCoin" with PKCE, for sites without a server.

No dependencies. Guide: [../../docs/INTEGRATION.md](../../docs/INTEGRATION.md). Example: `../../examples/node-shop/server.mjs`.
