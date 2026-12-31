# The DarkCoin Android app: build, release and code

For people who build or change the app. For using it, see [USER_GUIDE.md](USER_GUIDE.md#the-android-app).

## What it is

A native app (Kotlin, Jetpack Compose, Material 3) in `darkcoin/android`, package `com.aicodeplace.darkcoin`. It
works with any DarkCoin server: the user enters its address on first start. Android 10 (API 29) and newer.

It talks only to the server's phone app API, [`/api/app/...`](API.md#phone-app-api-apiapp). Every money rule (amounts,
the two-step transfer, the name check and its limit, payment checks) lives on the server; the app never decides
anything about money by itself.

## Getting the APK

`.github/workflows/darkcoin-apk.yml` runs on every push to `main` that changes `darkcoin/android/` (or by hand from
the Actions tab). It runs the unit tests, builds the release APK and replaces the **darkcoin-latest** release with
`DarkCoin.apk`.

The APK is signed with `app/sideload.keystore`, committed on purpose like the repository's other apps, so every build
installs as an update over the last one. It is a **sideload** key: anyone with the repository can sign an APK with
it. Before publishing on Google Play, or giving the app to people outside your circle, make a new key, keep it out of
the repository (pass it to CI as secrets), and tell users to uninstall the old app once (Android refuses an update
signed with a different key).

## Building on your computer

You need JDK 17 and the Android SDK (platform 35). Create `darkcoin/android/local.properties` (not committed):

```
sdk.dir=/path/to/Android/Sdk
```

Then, in `darkcoin/android`:

```bash
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease      # signed with the sideload key, minified
./gradlew :app:installDebug         # onto a phone connected with USB debugging
```

Or open `darkcoin/android` in Android Studio.

**Against a server on your computer:** start the server (see [DEPLOY.md](DEPLOY.md#locally)) with
`--host 0.0.0.0`, then in the app enter `http://10.0.2.2:8000` (Android emulator) or, for a real phone on USB,
run `adb reverse tcp:8000 tcp:8000` and enter `http://localhost:8000`. Plain `http://` is allowed only for
`localhost`, `127.0.0.1` and `10.0.2.2` (`res/xml/network_security_config.xml`); everything else must be `https://`.

## Tests

| Test | What it checks | How to run |
| --- | --- | --- |
| `MoneyTest` | Amount parsing and formatting, account-number check digits (same as the server), server-address cleaning | `./gradlew :app:testReleaseUnitTest --tests '*MoneyTest'` (CI runs this) |
| `ApiLiveTest` | The app's real network code against a running test-mode server: sign-up, sign-in, top-up, name check, two-step transfer, repeat confirm, cancel, statement, CSV, devices, remote sign-out, password change, sign-out | Start a server with `DC_DEV=1` on port 8766, then `./gradlew :app:testDebugUnitTest --tests '*ApiLiveTest' -PliveServer=http://127.0.0.1:8766` |
| `ScreenshotTest` | Renders the screens with sample data, light and dark, to PNG (no phone needed) | `./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest' -Pscreenshots=/some/dir` |

`ApiLiveTest` and `ScreenshotTest` skip themselves unless their property is given. `ScreenshotTest` uses Robolectric,
which downloads an Android runtime jar (about 200 MB) the first time. If Maven Central answers "429 Too Many
Requests", download `android-all-instrumented-15-robolectric-12650502-i7.jar` yourself into a folder and add
`-ProbolectricJars=<that folder>`.

The server has its own tests for the same routes: `darkcoin/server/tests/test_app_api.py`.

## Code map

`app/src/main/java/com/aicodeplace/darkcoin/`:

| File | What it holds |
| --- | --- |
| `MainActivity.kt` | Start-up, tabs and screen stack, Back button, app lock (on start and after 60 s away), shared links (`ACTION_SEND`) and `darkcoin://` links, `FLAG_SECURE` |
| `AppState.kt` | The UI state: signed in, theme, tab, screen stack, home data, snackbar |
| `Api.kt` | All HTTP calls and the data classes; a 401 signs the user out |
| `Store.kt` | Settings (server, theme, lock, hide) and the token, encrypted with AES-GCM under an Android Keystore key |
| `Money.kt` | Cents formatting and parsing, account-number grouping and check digits, dates |
| `Lock.kt` | Fingerprint or screen lock (BiometricPrompt, weak biometrics or device credential) |
| `Theme.kt` | Light and dark colour schemes (the same colours as the website's `style.css`), `Signals` for ok/warn/bad colours |
| `Components.kt` | Shared pieces: panels, banners, key-value rows, transaction rows, the top bar |
| `LoginScreen.kt` | Sign in / open account, server address check |
| `HomeScreen.kt` | Balance card, this month, send again, recent activity |
| `SendScreens.kt` | Send form with the live name check, "Are you sure?" review, "Money sent" |
| `MoreScreens.kt` | Top up, statement, receipt, pay a link, settings |
| `SecurityScreens.kt` | Change password, signed-in devices (sign out one, or everywhere else) |

## Rules when changing the app

1. **Keep money decisions on the server.** The app shows what `/api/app` returns; never add a client-side shortcut
   past the review step, the name check or the `accept_mismatch` tick.
2. **Ask for the screen lock before money leaves** (confirm transfer, pay) when the app lock is on.
3. Store the token only through `Store.token` (encrypted). Never log it, never put it in a URL.
4. Keep `allowBackup="false"`, the network security config, and `FLAG_SECURE` on by default.
5. When an `/api/app` route changes: update `Api.kt`, [API.md](API.md#phone-app-api-apiapp), the server test and
   `ApiLiveTest` together.
6. Every new colour goes into both colour schemes in `Theme.kt`, so light and dark both work.
7. Version numbers are automatic: CI sets `versionCode` to the run number and `versionName` to `1.0.<run>`, so each
   build installs over the previous one. Local builds are `1.0.0` (code 1).
