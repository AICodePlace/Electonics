# Weather Station phone app (Android)

An Android app for the weather station, for use on your home Wi-Fi. It has three tabs:

| Tab | Data from | What it shows |
|---|---|---|
| **Station** | The ESP8266 directly (`http://weather-esp.local/api/forecast`) | Temperature, feels-like, dew point, humidity, sea-level pressure with its 3 h trend, light. A barometer dial with the next-12-hours outlook (Zambretti), and the station's own 5-day forecast with confidence dots. |
| **Forecast** | The server (`/api/devices/{id}/forecast`) | The blended forecast: an hourly strip for 48 h, daily rows you can tap for details (rain, wind, UV, sunrise/sunset, sources), and current wind, sun and station status. |
| **History** | The server (`/api/devices/{id}/readings`) | Average/min/max for 24 h to 90 days, charts for temperature, humidity, pressure and light (touch a chart to read values), and a table of the readings. |

<p>
<img src="../docs/app-esp-0.png" width="200"> <img src="../docs/app-esp-1.png" width="200">
<img src="../docs/app-server-0.png" width="200"> <img src="../docs/app-history-0.png" width="200">
</p>

The Station tab works with just the ESP8266, no server needed. The other two tabs need the server.
No firmware change is needed.

## Install

Every push to `main` that changes `weatherstation/android/` builds the app on GitHub Actions and publishes it as the
**`weatherstation-latest`** release. On the phone:

1. Download [WeatherStation.apk](https://github.com/AICodePlace/electonics/releases/download/weatherstation-latest/WeatherStation.apk) (the `weatherstation-latest` release).
2. Open the file. Android asks you to allow installing apps from your browser or file manager the first time: allow it.
3. Later builds install as updates over the old one (they are all signed with the same key, `app/sideload.keystore`).

## Away from home

When the phone can't reach the station (you're not on the home Wi-Fi), the **Station** tab shows a switch,
*Use the server*. With it on, the tab shows the same readings and the station's own forecast from the server, as the
station uploaded them (every 5 minutes), with "measured … ago". The frost and rain alerts use the same data, so they
keep working on mobile data. The switch is on by default, and is also in Settings.

For this the phone needs to reach the server from outside your home. Your home address (`http://192.168.x.x:8000`)
only works on the home Wi-Fi, so add a second one in **Settings → Server address away from home**. Options:

- **Tailscale** (free, easiest): install it on the server machine and on the phone, then use the server's Tailscale
  address, e.g. `http://100.x.y.z:8000`. Nothing is exposed to the internet.
- A public address: a port forward on your router, or a small VPS / cloud host running the server. Use `https` if you do this.

The app tries the address that worked last time first, then the other one, so it switches between home and away by itself.

## Alerts (frost and rain)

The app can notify you from the **station's own readings** (no internet weather service). At home they come straight from the ESP8266; away from home from the server's copy of them (see above):

| Alert | When it fires | When it can fire again |
|---|---|---|
| **Frost** | The station's temperature drops below 3 °C (you can change the value). | After the temperature has been back at least 1 °C above it. |
| **Rain** | The station's 12-hour outlook turns to showers, rain or storm, **or** pressure falls 2 hPa or more in 3 h while humidity is 85 % or higher. | After the signal has gone away, and at most once every 3 hours. |

Both are on by default and can be switched off, or the frost value changed, in **Settings → Alerts from the station**.
On Android 13 and newer the app asks for permission to send notifications. *Send a test notification* shows what an
alert looks like.

The check runs every 15 minutes in the background (Android's shortest interval for background work) and on every
refresh while the app is open. Away from home it needs the server (above); a server copy older than 90 minutes is ignored, so a station that stopped uploading doesn't trigger alerts. Android may
delay background checks when the phone has been idle for a long time (battery saving). For more reliable checks, set
the app's battery use to *Unrestricted* in Android Settings → Apps → Weather Station → Battery.

## First start

Open **Settings** (the gear, top right):

- **Station address:** `weather-esp.local` by default (the firmware's `HOSTNAME` plus `.local`). If the station isn't found,
  type its IP address instead, e.g. `192.168.68.113`. The IP is in the serial log and in your router's device list.
- **Server address:** e.g. `http://192.168.1.10:8000`. Leave it empty if you only want the Station tab.
- **Station on the server:** appears when the server has more than one station.

*Test connection* checks both addresses. Pull down on any tab, or tap ↻, to refresh. The Station tab refreshes by itself
every minute while it's open. The app keeps the last data, so it opens with something to show even when you're away
from home.

## How it works

- The UI is a web page bundled in the app (`app/src/main/assets/web/`), in the same style as the server dashboard.
  `MainActivity` shows it full-screen in a WebView.
- Requests go through one native function (`Native.get`), so they aren't limited by browser rules (CORS), and plain
  `http://` on the local network is allowed.
- **Finding `weather-esp.local`:** most Android phones can't resolve `.local` names themselves, so `Net.kt` sends an
  mDNS query on the Wi-Fi (224.0.0.251:5353) and reads the station's address from the answer. The last address found
  is remembered, so the app still works if the router blocks multicast for a while.

## Build it yourself

You need JDK 17 and the Android SDK (Android Studio brings both).

```bash
cd weatherstation/android
./gradlew assembleRelease          # → app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

To work on the UI in a desktop browser, serve `app/src/main/assets/web/` (for example
`python3 -m http.server -d app/src/main/assets/web 8090`). In a browser the requests use `fetch`. The station's
`/api/forecast` already allows that; the server doesn't send CORS headers, so the Forecast and History tabs only load
inside the app.
