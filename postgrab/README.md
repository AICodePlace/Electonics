# PostGrab: download a Reddit user's media (Android)

Enter a Reddit username and PostGrab downloads everything they posted: pictures, galleries, GIFs and
videos (with sound). Then browse it all in the built-in gallery.

Download [**PostGrab.apk**](https://github.com/AICodePlace/Electonics/releases/download/postgrab-latest/PostGrab.apk)
on the phone and open it to install. GitHub Actions builds it on every change.

## Use it

1. **Sign in.** Tap *Sign in to Reddit*. Reddit's own sign-in page opens inside the app. PostGrab never sees your
   password; Reddit's session cookie stays in the app's private storage until you tap *Sign out*.
   Google or Apple sign-in does not work inside apps, so use your Reddit username and password
   (Reddit's account settings let you set a password if you signed up with Google).
2. **NSFW profiles** need *Show mature content* on in your Reddit account. If it is off, PostGrab says so and
   opens Reddit's settings for you.
3. **Download.** Type a username (`name`, `u/name` or a profile link), or share a profile link to PostGrab from the
   Reddit app. Choose pictures, videos and GIFs, and tap *Download*. It keeps going in the background with a
   progress notification; *Stop* is in the app and in the notification.
4. **Gallery tab.** One card per user, with a sample picture. Tap a user to see all their files, and tap a file for
   full screen: swipe between files, pinch to zoom pictures (double-tap to reset), videos play with controls.

Files are saved in **Download/PostGrab/<username>/**, named `2026-12-29_<postid>_<n>_<title>.jpg`, so they sort by
date. Under *Users*, **Get new** fetches only posts since last time, and **Scan all** reads everything again and fills
any gaps.

## What it gets

| Post | Saved as |
| --- | --- |
| Picture (i.redd.it, Imgur, others) | the picture |
| Gallery | every picture, in order (`_1`, `_2`, …) |
| Reddit video | MP4 with its sound joined in on the phone |
| GIF / animated gallery item | MP4 (or GIF when only that exists) |
| Imgur `.gifv` | MP4 |
| RedGifs | the HD MP4 |
| Crosspost | the original post's media |
| Text posts, links to other sites | skipped (the activity log counts them) |

Limits: PostGrab sees what your account sees on reddit.com, nothing more. Following a user unlocks nothing extra,
and posts a user hid from their profile are not listed. Reddit stops each listing at about 1,000 posts, so *Deep scan*
(on by default) also reads the top, hot and controversial listings to find older posts. Imgur albums are not
downloaded. PostGrab pauses about a second between listing pages to stay within Reddit's limits.

## How it works

- `core/` (plain Kotlin, unit-tested): reads Reddit listing JSON and finds the media in each post.
- `app/`: the WebView sign-in (`LoginActivity`), requests as the signed-in browser (`Net.kt`: www.reddit.com
  with the session cookies, or the API host the Reddit website uses, with its session token), a foreground service that
  reads listings while three workers download (`DownloadService`), saving through MediaStore and joining video and
  sound with MediaMuxer (`Files.kt`), and the gallery (`Gallery.kt`).

```bash
./gradlew :core:test :app:assembleRelease
```
