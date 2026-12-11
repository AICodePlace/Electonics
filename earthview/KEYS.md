# EarthView: free accounts and API keys

**You don't need any account to use EarthView.** Almost every source in the app is open and needs no key.
Only one feature needs a free sign-up: **recent Sentinel-2 photos** (Copernicus).

| Source | What you get in the app | Account? | Cost |
|---|---|---|---|
| NASA EPIC | Whole-Earth photos (Earth tab) | No (NASA key optional) | Free |
| NASA GIBS / Worldview | Daily VIIRS photo, GOES and Himawari live, IMERG rain, Blue Marble | No | Free |
| EUMETSAT View Service | Meteosat (MTG) live pictures of Europe, Africa and the Atlantic | No | Free |
| EOX Sentinel-2 cloudless | 10 m cloud-free photo of any place | No | Free (non-commercial, CC BY 4.0) |
| Open-Meteo | Weather forecast and place search | No | Free (non-commercial) |
| OpenStreetMap | Street map | No | Free |
| **Copernicus Data Space** | **Recent real Sentinel-2 photos (every 2–5 days, 10 m)** | **Yes: free account + OAuth client** | Free (monthly quota) |
| NASA API (api.nasa.gov) | Same EPIC photos through NASA's API gateway | Optional | Free |

---

## 1. Copernicus Data Space (recommended, ~5 minutes)

This unlocks the **Recent Sentinel-2 photos** card on the Place screen: real pictures of your place from the
last 45 days with the cloud cover of each pass, so you can pick a clear day.

1. **Create the account.**
   Open <https://dataspace.copernicus.eu/> and click **Login → Register**.
   Fill in name, email and password, accept the terms and confirm the email they send you.
2. **Open the Sentinel Hub dashboard.**
   Go to <https://shapps.dataspace.copernicus.eu/dashboard/> and log in with the same account.
3. **Create an OAuth client.**
   Open **User settings** (top right), then **OAuth clients → + Create**.
   Give it a name such as `EarthView phone`. The expiry date is optional (leave it empty for no expiry).
   Click **Create**.
4. **Copy both values right away.**
   - **Client ID**: looks like `sh-1a2b3c4d-....`
   - **Client secret**: shown **only once**. Copy it before you close the dialog.
     If you lose it, delete the client and make a new one.
5. **Paste them into the app.**
   EarthView → **Settings → Copernicus** → paste **Client ID** and **Client secret** → **Save and test**.
   You should see "✅ Copernicus login works".

**Free quota:** the free tier includes thousands of image requests per month, far more than one person viewing
places needs. Each picture you open uses one request, and each list of passes uses one more. You can see your
usage in the dashboard under **Usage**.

**Attribution:** pictures show "Contains modified Copernicus Sentinel data [year]". Keep it if you share them.

---

## 2. NASA API key (optional, 1 minute)

EPIC already works without a key: the app reads it straight from `epic.gsfc.nasa.gov`.
Add a key only if that server is down or you want to use NASA's API gateway instead.

1. Open <https://api.nasa.gov/>.
2. Fill in **First name, Last name, Email** and click **Signup**.
3. The key is shown on the page and emailed to you (a 40-character string).
4. EarthView → **Settings → NASA API key** → paste → **Save**.

**Limit:** 1,000 requests per hour per key. (`DEMO_KEY`, the shared test key, allows only 30 per hour, so a
personal key is better.)

---

## 3. Optional extras (not needed by the app)

These are free too. They're for working with the raw data on a computer, not for EarthView.

- **NASA Earthdata login**: <https://urs.earthdata.nasa.gov/users/new>. Used to download raw MODIS, VIIRS and
  Landsat files from Earthdata Search and Worldview.
- **USGS EarthExplorer**: <https://ers.cr.usgs.gov/register>. The Landsat archive back to 1972.
- **EUMETSAT Data Store**: <https://user.eumetsat.int/>. Raw Meteosat data files. The live pictures in the app
  come from the open View Service and need no account.
- **Google Earth Engine**: <https://earthengine.google.com/>. Free for non-commercial research. You write analysis
  scripts in Python or JavaScript.

---

## Where the keys are kept

The keys are stored **only on your phone**, encrypted with a key held in the Android Keystore. They are sent only
to the service they belong to: the Copernicus ID and secret go to `identity.dataspace.copernicus.eu`, and the
NASA key goes to `api.nasa.gov`. To remove a key, clear its field in Settings and tap **Save**.

## Troubleshooting

| Message | What to do |
|---|---|
| "the key or login was refused (HTTP 401)" | The client ID or secret is wrong, or the client has expired. Make a new OAuth client. |
| "too many requests (HTTP 429)" | You reached a rate limit. Wait a minute. For NASA, use your own key instead of none. |
| "No image for this time or place" | Daily photos have gaps between orbits, and today's picture fills in during the day. Try the day before. |
| No Sentinel-2 passes | Polar regions in winter get no daylight passes. Try a wider zoom or another place. |
