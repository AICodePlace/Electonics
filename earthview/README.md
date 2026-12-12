# EarthView: Earth from space, weather satellites and forecasts

## Install
Download **[EarthView.apk](https://github.com/AICodePlace/electonics/releases/download/earthview-latest/EarthView.apk)** on your phone and open it.
Each push to `earthview/` builds a new APK at the same link.

Everything uses free sources, and **no account is needed**. One free sign-up (Copernicus) adds recent Sentinel-2
photos. See **[KEYS.md](KEYS.md)** for what to register and how.

## Screens
- **Earth:** the whole sunlit Earth from NASA's EPIC camera, 1.5 million km away. It takes 10–20 pictures a day.
  Swipe or press **Play** to watch the Earth turn, and go back day by day to 2015. You can pick natural or
  enhanced colour, and tap a picture for the full 2048 px image with pinch-to-zoom.
  **Weather and photos at the centre** opens the place under the middle of the picture.
- **Map:** a world map you can pan and zoom, with a choice of picture:
  - **Sentinel-2 (10 m)**: cloud-free, enough detail to see streets and fields.
  - **Daily photo (VIIRS)**: the whole planet every day, with a date picker.
  - **Blue Marble** and **Streets** (OpenStreetMap).

  You can put **weather on top**, with adjustable opacity:
  - **Meteosat live** (Europe, Africa, the Atlantic, every 10 min) and **Meteosat infrared**.
  - **GOES-East and GOES-West live** (the Americas and the Pacific).
  - **Himawari infrared** (Asia and Australia).
  - **Rain (IMERG)**.
  - Place names and coastlines.

  Tap any point for **Weather & photos** there.
- **Place:** search for a town (Open-Meteo), use **📍 your location**, or pick a recent place. You get:
  - **Weather:** now, the next 24 hours and 7 days (temperature, rain chance, wind, gusts, clouds, pressure,
    sunrise and sunset).
  - **Live weather satellite:** the satellite that sees the place best is chosen automatically (Meteosat, GOES-East,
    GOES-West or Himawari). There are Close, Region and Wide zooms, and **▶ Last 2 hours** shows a 12-frame animation.
  - **Daily photo from orbit:** NASA VIIRS true colour at 100, 300 or 1000 km wide, any day, from NOAA-20 or NOAA-21.
  - **Detailed photo (10 m):** the Sentinel-2 cloudless mosaic at 2–30 km wide.
  - **Recent Sentinel-2 photos** (free Copernicus account): every pass of the last 45 days with its cloud cover.
    Tap one to get a real 10 m picture of that day.
- **Settings:** the optional Copernicus and NASA keys (stored encrypted with the Android Keystore), clearing the
  cache, and links to every source.

## Sources
| Data | Provider | Key |
|---|---|---|
| Whole-Earth pictures | NASA EPIC (DSCOVR) | none (NASA key optional) |
| Daily VIIRS, GOES, Himawari, IMERG, Blue Marble | NASA GIBS | none |
| Meteosat Third Generation live | EUMETSAT View Service | none |
| Sentinel-2 cloudless mosaic | EOX (CC BY 4.0) | none |
| Recent Sentinel-2 photos | Copernicus Data Space (Sentinel Hub API) | free OAuth client |
| Forecast and place search | Open-Meteo | none |
| Street map | OpenStreetMap | none |

## Code
- `core/`: plain Kotlin with no Android code. It holds the URL builders for every source, JSON parsing for
  EPIC, Open-Meteo and the Copernicus catalog, and the Copernicus OAuth and Process API client.
- `app/`: Jetpack Compose UI, osmdroid for the map, and Coil for pictures.

## Tests
```
cd earthview && ./gradlew :core:test
```
The tests check every tile and snapshot URL, the choice of satellite by longitude, the animation frame times, and
the EPIC and forecast parsing. They also run the Copernicus token, catalog and picture requests against a local
fake server: one token reused across calls, the form encoding, and the request bodies.
