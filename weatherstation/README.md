# ESP8266 weather station with local forecasting

Built for the ideaspark *Weather Station & Weather Instrument* kit (ESP8266 + DHT11 + BMP180 + BH1750).
It runs on a plain NodeMCU (no display) or on the ideaspark board with the 0.96" OLED.

```mermaid
flowchart LR
  subgraph ESP8266
    S[DHT11 / BMP180 / BH1750] --> A[30 s samples -> 5 min averages<br/>+ 7 days of hourly history in flash]
    A --> F[Local forecaster<br/>next 12 h + 5 days]
    F --> W[On-device web page<br/>http://weather-esp.local]
  end
  A -- "POST /api/readings<br/>readings + device forecast" --> API
  subgraph Server [Server - FastAPI + SQLite]
    API --> DB[(SQLite)]
    DB --> SF[Server forecast<br/>physics + analog history<br/>+ optional Open-Meteo]
    DB --> UI[Web UI: history charts<br/>+ server & device forecasts]
    SF --> UI
  end
```

| Part | Folder | What it does |
|---|---|---|
| Firmware | [`firmware/`](firmware) | Reads the sensors, stores hourly history, makes a 1-5 day forecast **on the ESP**, uploads to the server (and queues readings while offline), serves a small forecast-only page. |
| Backend + UI | [`server/`](server) | REST API, SQLite storage, a forecast that blends the local model, your own history and the Open-Meteo weather model, and a weather-app style dashboard. |
| Phone app | [`android/`](android) | Android app with three tabs: live data and forecast from the ESP, the server's blended forecast, and history charts. Install from the `weatherstation-latest` release. |
| Wiring | [`docs/`](docs) | Connection diagrams (SVG + PNG). |

![dashboard](docs/ui-desktop.png)

The dashboard: the sky background follows the current weather and day/night. It has animated weather icons, live gauges (humidity, pressure trend, light, wind, sun, feels-like, station health), a 48-hour strip with temperature curve and rain chance, a 5-day list with temperature range bars (tap a day for rain mm, wind, UV, sunrise/sunset and how each source contributed), and history charts for 24 h to 90 days with a table view. It works on phones too.

<img src="docs/ui-mobile.png" width="320" alt="mobile dashboard">

---

## 1. Wiring

All sensors run on **3.3 V**. The BMP180 and BH1750 share the I2C bus; the DHT11 uses one GPIO.

### Plain NodeMCU (no display): `nodemcu` firmware build

![NodeMCU wiring](docs/wiring-nodemcu.png)

| Sensor pin | NodeMCU pin |
|---|---|
| BMP180 VIN, BH1750 VCC, DHT11 + | **3V3** |
| BMP180 GND, BH1750 GND, DHT11 - | **GND** |
| BMP180 SDA, BH1750 SDA | **D2** (GPIO4) |
| BMP180 SCL, BH1750 SCL | **D1** (GPIO5) |
| DHT11 DATA / OUT / S | **D7** (GPIO13) |
| BH1750 ADDR | leave unconnected or connect to GND (address 0x23) |

### ideaspark board with the OLED: `nodemcu_oled` firmware build

The on-board OLED already uses **D6 (SDA) / D5 (SCL)**, so the sensors join that bus:

![OLED board wiring](docs/wiring-oled-board.png)

| Sensor pin | Board pin |
|---|---|
| VIN/VCC/+ | 3V3 |
| GND/- | GND |
| SDA (BMP180, BH1750) | **D6** (GPIO12) |
| SCL (BMP180, BH1750) | **D5** (GPIO14) |
| DHT11 DATA | **D7** (GPIO13) |

### Powering the board

- **USB (easiest):** any 5 V USB phone charger (1 A or more) into the micro-USB port.
- **5 V on pins:** +5 V to **VIN** and - to **GND**. These are the bottom-left pins next to the USB port, shown in purple in the diagrams. Don't power it from VIN and USB at the same time.
- **Never connect 5 V to a 3V3 pin.** It bypasses the regulator and destroys the ESP8266 and the sensors.
- The station draws about 80 mA (about 0.4 W). A 10,000 mAh power bank lasts roughly 3-4 days.

Tips
- The sensor pin headers in the kit come unsoldered, so solder them first. Loose breadboard contacts are the most common cause of "sensor MISSING".
- Keep the DHT11 and BMP180 a few cm away from the ESP board, which warms up. Mount the station in the shade, outdoors, with free airflow. The BH1750 should face the sky.
- Don't use D3, D4 or D8 for the DHT11: they are boot-mode pins.

---

## 2. Firmware (ESP8266)

> **First time?** [LAPTOP_SETUP.md](LAPTOP_SETUP.md) covers what to install on your laptop (USB driver, VS Code + PlatformIO, Git), plus troubleshooting.

You need [PlatformIO](https://platformio.org/install): the VS Code extension, or `pip install platformio`.

```bash
cd firmware
cp include/station_config.example.h include/station_config.h   # then edit it
pio run -e nodemcu -t upload          # board without display
# pio run -e nodemcu_oled -t upload   # ideaspark board with OLED
pio device monitor                    # 115200 baud
```

In `station_config.h`, set at least:
- `WIFI_SSID` / `WIFI_PASSWORD`
- `SERVER_URL` (for example `http://192.168.1.10:8000`), `DEVICE_ID`, and `DEVICE_API_KEY`, which must match the server's `DEVICE_API_KEYS`
- **`ALTITUDE_M`**: the station's altitude. The forecast uses sea-level pressure, so a wrong altitude gives a permanently wrong forecast.
- `TZ_POSIX` (examples are in the file) and `NORTHERN_HEMISPHERE`

What it does:
- Samples every 30 s and uploads the 5-minute averages. If the server or Wi-Fi is down, up to 8 h of readings are queued and sent later in batches.
- Keeps 7 days of hourly averages in RAM and in LittleFS flash, so they survive reboots. After a reflash it pulls its history back from the server (`/api/devices/{id}/hourly`).
- Recomputes the forecast every 5 minutes and sends it along with the readings.
- Web page at `http://weather-esp.local/` (or its IP) shows the current readings and the forecast. JSON is at `/api/forecast`.
  - **Opening it in a phone browser:** phone browsers (Android Chrome in particular) can't resolve `.local` names, so `http://weather-esp.local/` shows "can't reach / offline" even when the station is up. Use the board's **IP** instead (`http://<ip>/` — the OLED's bottom line and your router both show it), or tap **Settings → "Open the station's page in your browser"** in the app, which finds the IP for you. The app itself works regardless because it resolves `.local` on its own. On a laptop, install mDNS (Avahi/`libnss-mdns` on Linux, Bonjour on Windows; macOS already has it) to make `.local` work in the browser.
- With the OLED build: current values plus 3 days on the display.
- **Wi-Fi watchdog:** if Wi-Fi stays down for 60 s, or the board is "connected" but the router stops answering pings 3 minutes in a row, it restarts. It keeps doing that about once a minute until Wi-Fi is back. Unsent readings are saved to flash before each restart and sent after it. The ping check only switches on after the router has answered once, so a router that ignores pings never causes restarts.

### Flashing over Wi-Fi (OTA)

After the first USB flash, the board accepts new firmware over Wi-Fi. Set `OTA_PASSWORD` in `station_config.h`, then:

```bash
export WEATHER_OTA_PASSWORD=...     # same value as OTA_PASSWORD
pio run -e nodemcu_ota -t upload    # finds the board as weather-esp.local
# if .local names don't resolve:  ... -t upload --upload-port <board IP>
```

The board connects back to your PC on TCP port **38266**, so allow that port in the PC's firewall if the upload stops at "Waiting for device". The OTA build is the plain NodeMCU one; for the OLED board, copy the `nodemcu_ota` env and extend `env:nodemcu_oled` instead.

Forecaster unit tests run on your PC with `pio test -e native`.

---

## 3. Server

### Run with Docker (recommended)

```bash
cd server
cp .env.example .env        # set DEVICE_API_KEYS, TZ_NAME, ...
docker compose up -d --build
# UI:  http://<server>:8000/      API docs: http://<server>:8000/docs
```

### Run without Docker

```bash
cd server
python -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
DEVICE_API_KEYS=change-me-device-key TZ_NAME=Europe/Athens LOCATION=Athens uvicorn app.main:app --host 0.0.0.0 --port 8000
```

### Try it without hardware

```bash
python tools/simulate_device.py --url http://localhost:8000 --key change-me-device-key --days 20 [--live]
```

### Configuration (`.env`)

| Variable | Default | Meaning |
|---|---|---|
| `DEVICE_API_KEYS` | *(empty = open, dev only)* | Comma-separated keys that devices send in `X-API-Key` |
| `TZ_NAME` | `UTC` | IANA time zone used for "days" (for example `Europe/Athens`) |
| `NORTHERN_HEMISPHERE` | `true` | Season handling in the Zambretti forecast |
| `FORECAST_DAYS` | `5` | 1-7 |
| `DB_PATH` | `data/weather.db` | SQLite file (`/data/weather.db` in Docker) |
| `RETENTION_DAYS` | `730` | Older readings are deleted at startup |
| `LATITUDE` + `LONGITUDE`, or `LOCATION` | *(none)* | Station location (`LOCATION=Athens` is looked up once). **Set it**: it turns on the Open-Meteo blend |
| `LOCATION_NAME` | | Name shown in the UI |
| `OPENMETEO_ENABLED` | `true` | Blend in the Open-Meteo weather model (free, no API key) |
| `OPENMETEO_WEIGHT_DAY1` / `OPENMETEO_WEIGHT_MAX` | `0.55` / `0.9` | Model weight for tomorrow, rising linearly to day 5 |

### API

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/readings` | Device upload (header `X-API-Key`). Body: `{device_id, readings:[{ts?, temperature, humidity, pressure, pressure_sea, lux}], forecast?, status?}`. Returns `server_time` (the ESP uses it to set its clock if NTP fails). |
| `GET` | `/api/devices` | Stations with their latest reading |
| `GET` | `/api/devices/{id}/latest` | |
| `GET` | `/api/devices/{id}/readings?hours=72&bucket=auto\|raw\|hour\|day` | History |
| `GET` | `/api/devices/{id}/hourly?hours=168` | Compact hourly arrays (used by the ESP) |
| `GET` | `/api/devices/{id}/forecast` | `{server: {now, today, days[], hourly[], location, method}, device: {...}}` |
| `GET` | `/api/config` | Time zone, location, whether the model blend is active |
| `GET` | `/api/health` | |

Tests: `pip install -r requirements-dev.txt && pytest`.

### Deployment notes
- Put the server behind a reverse proxy (Caddy or nginx) for HTTPS. If the UI must not be public, add basic auth there: the read endpoints are not authenticated. The ingest endpoint is protected by the API key.
- The ESP accepts `https://` server URLs but does not verify the certificate (`setInsecure()` in `main.cpp`). For a server on the internet, pin the certificate fingerprint.
- Back up the SQLite volume (`weather-data`).

---

## 4. How the forecast works (and how far to trust it)

The ESP and the server share the same core algorithm: `firmware/lib/forecast/forecast.cpp` in C++ and `server/app/forecast.py` in Python. A parity test keeps the two in sync.

1. **Next 12 h**: the classic **Zambretti** forecaster, from sea-level pressure, its 3-hour tendency (±1.6 hPa) and the season.
2. **Days 1-5**: the pressure is projected forward. The current tendency fades over about 18 h and the pressure drifts back toward the mean over about 72 h. Each day is classified with Zambretti, and the projected pressure plus recent humidity give a rain probability.
3. **Temperature**: min/max of the last complete days, weighted toward the most recent, plus a damped trend. The day's range widens under high pressure (clear skies) and narrows on wet days.
4. **Light (BH1750)** gives the current sky state around midday: clear, partly cloudy or overcast, compared with the brightest recent hours.
5. **Confidence** falls with lead time and when there is little history (< 3 days).

The **server** adds:
- **Analog forecasting**: once it has more than 10 days of data, it finds past moments with similar pressure, tendency, humidity and temperature. It then nudges the forecast toward what actually happened in the days after them. The forecast improves as your own history grows.
- **Open-Meteo blend for the long range** (on by default once the location is set). It uses a real numerical weather model, corrected for the difference between the model and your own sensor over the last 24 h. The model's share grows with lead time: 55% tomorrow, then 64%, 73%, 81% and 90% by day 5. Your local sensors matter most for the next day, and the model dominates days 3-5 where local methods can't see incoming weather systems. The model also provides the hourly outlook, wind, UV and sunrise/sunset. If the API is unreachable, the last good answer is reused for up to 12 h; after that the forecast falls back to local-only.

**Honest expectations:** with only local sensors, pressure-based forecasting is good for about 12-24 h and gives a useful trend for 2-3 days. That's why the server blends in Open-Meteo for the long range. The ESP's own on-device forecast (the "On-device" tab) stays local-only, so it works without internet.
