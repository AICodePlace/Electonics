# PostGrab: download a Reddit user's or community's media (Android)

Enter a Reddit username or a community (subreddit) and PostGrab downloads everything posted there: pictures,
galleries, GIFs and videos (with sound). Then browse it all in the built-in gallery.

Download [**PostGrab.apk**](https://github.com/AICodePlace/Electonics/releases/download/postgrab-latest/PostGrab.apk)
on the phone and open it to install. GitHub Actions builds it on every change.

## Use it

1. **Sign in.** Tap *Sign in to Reddit*. Reddit's own sign-in page opens inside the app. PostGrab never sees your
   password; Reddit's session cookie stays in the app's private storage until you tap *Sign out*.
   Google or Apple sign-in does not work inside apps, so use your Reddit username and password
   (Reddit's account settings let you set a password if you signed up with Google).
2. **NSFW profiles** need *Show mature content* on in your Reddit account. If it is off, PostGrab says so and
   opens Reddit's settings for you.
3. **Download.** Pick *User* or *Community* and type the name (`name`, `u/name`, `r/name` or a link; typing `r/` or
   `u/` picks the switch for you). Tick *Photos*, *Videos* (GIFs count as videos) or both, and tap *Download*. It keeps going in the
   background with a progress notification; *Stop* is in the app and in the notification.
4. **Or share from the Reddit app.** Tap *Share* on a profile, a community or a post, then pick PostGrab. For a post,
   PostGrab looks up who posted it and offers *Download u/<author>* and *Download r/<community>*. Reddit's short
   share links work too.
5. **Gallery tab.** Each user or community has a *Photos* card and a *Videos* card, each with a sample. Tap one to
   see all its files, and tap a file for full screen: swipe between files, pinch to zoom pictures (double-tap to reset), videos play with controls.

Files are saved in **Download/PostGrab/<username>/** and **Download/PostGrab/r/<community>/**, in a **Photos** and a
**Videos** folder, named `2026-12-29_<postid>_<n>_<title>.jpg`, so they sort by date.

Everything you download stays under *Downloaded*, with what you chose for it. Tick *Photos* or *Videos* there to change
it: turn on *Videos* for a user you took only photos from, tap **Get new**, and PostGrab reads all their posts once to
fetch the videos (after that, *Get new* is quick again). **Get new** fetches only posts since last time, and
**Scan all** reads everything again and fills any gaps. **Remove duplicates** finds copies of the same photo or video, including reposts that Reddit re-compressed (it compares
how they look, from a tiny fingerprint, and their shape and length). It keeps the best-quality one of each, deletes exact
copies, and moves look-alikes to Android's trash (restorable for 30 days, in case two different photos looked alike).
Downloads skip copies too: by address before downloading, and by contents and by look after. **Delete** asks whether to *remove it from the list* (the files
stay) or *delete the files too*. Files saved by an earlier install of the app need Android's OK to delete.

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
and posts a user hid from their profile are not listed. Private communities work only if your account is a member;
a quarantined community must be opened once on reddit.com to accept the warning. Reddit stops each listing at about
1,000 posts, so *Deep scan* (on by default) also reads the top, hot and controversial listings (for communities also
top of the year, month and week) to find older posts. A big community can have far more posts than all those
listings reach together, so expect its most recent and most popular posts, not every post ever. Imgur albums are not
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
