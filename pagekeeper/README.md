# PageKeeper — save pages for offline reading

An Android app that saves web pages for **offline reading** with a clean **reader view**. Share a link
from Chrome (or any app) and PageKeeper fetches the page, pulls out the article, downloads its images, and
stores it on the phone. No account, no server — everything stays on the device.

<p>
<img src="docs/library.png" width="200"> <img src="docs/reader-toggle.png" width="200">
<img src="docs/original-view.png" width="200"> <img src="docs/aa.png" width="200">
</p>

## What it does

- **Share to save.** In Chrome, open a page → **Share** → **Save to PageKeeper**. It saves in the background and
  the browser comes right back. You can also paste a link with the **+** button.
- **Offline.** The article text and its images are stored on the phone, so saved pages open with no connection.
- **Reader view.** The page is reduced to the article — no ads, menus or pop-ups — using the Mozilla Readability
  engine. Adjust the text size and pick a theme: Light, Sepia, Dark or OLED black.
- **Auto-scroll.** Tap the ▶ button in the reader to scroll the article hands-free; a floating control lets you set
  the speed (six levels, remembered) and pause. Touching the page pauses it, and it stops at the end.
- **Reader *or* Original.** A **Reader / Original** toggle at the top of every saved page switches between the clean
  reader article and the page **as it was** — its own layout, images and styles — captured for offline viewing too
  (scripts and trackers stripped). Both are stored on the phone.
- **Full-text search.** The search box on the library matches your words against the **title and the whole article
  text**, not just the title — so you can find a page by something it said inside. It also matches a page's **tags
  and group name**, so a search like "recipe" finds everything you tagged that way.
- **Tags.** Tag a page (⋯ → *Tags…*) to say what it's about, picking from tags you've used before or typing new ones.
  Tags show on the card; tap one to find every page like it. The **tag button** in the header opens a **tag manager**
  to rename or delete a tag across all pages at once.
- **Reorder.** Put pages in the order you want with ⋯ → *Move up / Move down*. Moving a **group** moves the whole
  block (all its pages) together; move a page inside a group to reorder its chapters. New saves still arrive on top.
- **Groups.** Collect related pages (a book's chapters, a series) under one **collapsible header** via ⋯ → *Add to
  group*. Tap the header to show/hide its pages; within a group they order by the chapter number in the title. Tap a
  page to read it. Star, pause/resume and full-text search keep working inside groups.
- **Group by site.** Tap **By site** on the library to reorganise everything into one collapsible header per website
  it came from, with that site's pages inside — and your own groups nested within each site. Tap a site to show/hide
  it; the view is remembered. Long-press a site header (in select mode) to pick every page from that site at once.
- **Select several at once.** Long-press a page to start selecting, tap more to add/remove them, then tap the group
  button to drop them all into one group, or the **trash button to delete them** (with a confirm). Long-pressing or
  tapping a **group header** in select mode picks every page inside it, so you can delete a whole group in one go. A
  group header's ⋯ lets you **rename** the group or **ungroup** all its pages.
- **Rename a page.** If a site gives a page a poor title (e.g. "Untitled page"), ⋯ → *Rename* lets you set your own.
- **Bookmarks, read status & ratings.** Tap the ribbon in the reader to save your spot (resumes there next time);
  pages mark themselves read when you reach the end (or ⋯ → *Mark as read*); rate a page 1–5 stars. The **Bookmarks**
  and **Read** tabs filter the library to each.
- **Remembers your place.** Open a page and come back and the library is right where you left it — no scrolling back
  down to find where you were.
- **Library.** A searchable list with the title, site, reading time and a thumbnail. Swipe into a page, or use the
  ⋯ menu to open the original in the browser, share the link, or delete.
- **Live save progress.** While a page is saving, its card shows a step checklist — *Fetching the page → Reading the
  article → Downloading images → Saving the original copy → Finishing up* — with a tick on each finished step, a
  spinner (and an image count) on the one in flight, and the rest greyed out. If a save fails, a red ✕ marks the exact
  step it stopped on, so you can see where it got stuck.
- **Notification** when a shared page has finished saving (or if it couldn't be fetched — tap to retry).
- **Backup & sync.** The **⚙** button in the header opens *Backup & sync*: **Export** your whole library to a `.zip`
  (or **Import** one back) — the same format the [desktop app](../pagekeeperdesktop/) uses, so your library moves
  between phone and computer unchanged. You can also set a **sync server** address for the upcoming self-hosted
  automatic sync.

## Install

Every push to `main` under `pagekeeper/` builds the app on GitHub Actions and publishes it as the
**`pagekeeper-latest`** release. On the phone:

1. Download [**PageKeeper.apk**](https://github.com/AICodePlace/Electonics/releases/download/pagekeeper-latest/PageKeeper.apk).
2. Open the file and allow installing from your browser when Android asks.
3. Later builds install as updates (all signed with the same key, `app/sideload.keystore`).

On Android 13+ the app asks for permission to post the "saved" notifications; it still works if you decline.

## How it works

- The UI (library + reader) is a web page bundled in `app/src/main/assets/web/`, shown full-screen in a WebView.
- **Saving** runs in an expedited `WorkManager` job (`SaveWorker`): it downloads the HTML, runs
  [readability4j](https://github.com/dankito/Readability4J) (a JVM port of Mozilla Readability) to extract the
  article, sanitizes it with jsoup (scripts and junk removed), downloads the images, and writes
  `content.html` + `meta.json` into `filesDir/pages/<id>/`. The job is expedited (so it starts right away rather
  than being deferred while the phone is idle) and carries no network constraint — the fetch handles connectivity
  itself, retrying with backoff when the device is genuinely offline, so a save never sits waiting for the system to
  decide the network is "good enough." Connections aren't pooled, so a stale socket after a network change can't
  hang the next request.
- The same job also saves the page **as it was** to `original.html` (`Archive.saveOriginal`): the raw HTML with its
  images and stylesheets downloaded and relinked to local copies, and everything executable (scripts, frames, event
  handlers) removed. Downloads are shared with the reader's images via one bounded `Assets` cache.
- For search, the article's plain text is written to `search.txt`; `Store.search` matches every query word against
  the title, site and that text, so the library can be searched by content, not just by title.
- The saved folder is served back to the WebView at `/pages/` by `WebViewAssetLoader.InternalStoragePathHandler`,
  so the reader, the original page and their images load offline with no `file://` access.
- Nothing leaves the phone except the requests to the sites you save.

## Build it yourself

JDK 17 + the Android SDK (Android Studio brings both).

```bash
cd pagekeeper
./gradlew assembleRelease     # → app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

To work on the UI in a desktop browser, serve `app/src/main/assets/web/` — it falls back to a small demo set
when the native bridge isn't present.

## Limits

- Pages behind a login or a paywall save only what a logged-out visitor sees.
- A few sites render their article entirely with JavaScript; there may be little to extract. "Open original"
  always works.
- Images are capped (about 40 per page, 25 MB total) to keep saves quick and small.
