# Laptop setup: build the firmware and connect to the ESP8266

This guide covers what to install on your laptop (Windows, macOS or Linux) to build the weather-station firmware, upload it to the board, and see its log.

You need a USB driver for the board, VS Code with the PlatformIO extension (which brings all the ESP8266 tools), and Git. If you also want to run the server on the laptop, add Docker or Python.

---

## 1. USB driver for the board

The NodeMCU in the kit talks to the laptop through a **CH340** USB-to-serial chip.

| OS | What to do |
|---|---|
| **Windows** | It usually installs itself when you plug the board in. Check Device Manager → *Ports (COM & LPT)* for **USB-SERIAL CH340 (COMx)**. If it's not there, install the **CH341SER** driver from the chip maker, WCH ([wch-ic.com](https://www.wch-ic.com/downloads/CH341SER_EXE.html)). |
| **macOS 11 or newer** | Built in, so nothing to install. The board shows up as `/dev/cu.usbserial-…` or `/dev/cu.wchusbserial…`. |
| **Linux** | Built in. Give your user access to serial ports with `sudo usermod -aG dialout $USER`, then log out and back in. On Ubuntu, if the port appears and then disappears, run `sudo apt remove brltty` (that braille service grabs CH340 devices). |

> **Use the micro-USB cable from the kit.** Many phone cables only charge and carry no data. With one of those, the board won't show up at all.

---

## 2. Build and upload tools

1. **[VS Code](https://code.visualstudio.com/)**
2. The **PlatformIO IDE** extension. In VS Code: Extensions → search "PlatformIO IDE" → Install, then restart VS Code.
3. **[Git](https://git-scm.com/)**, to get the code.

The first build downloads the ESP8266 toolchain and every library the firmware uses (ArduinoJson, BMP085, DHT, BH1750, OLED driver) automatically. It takes a few minutes and needs internet. Later builds are fast.

**Command line instead of VS Code:** install Python 3, then run `pip install platformio`. That gives you the same `pio` command used below.

---

## 3. Get the code, configure, upload

```bash
git clone https://github.com/AICodePlace/electonics
cd electonics/weatherstation/firmware
cp include/station_config.example.h include/station_config.h
```

Edit `include/station_config.h`:

| Setting | What to put |
|---|---|
| `WIFI_SSID`, `WIFI_PASSWORD` | Your Wi-Fi (2.4 GHz: the ESP8266 can't use 5 GHz) |
| `SERVER_URL` | Address of the server, e.g. `http://192.168.1.10:8000` |
| `DEVICE_ID` | A name for this station, e.g. `esp-garden` |
| `DEVICE_API_KEY` | Must match one of the server's `DEVICE_API_KEYS` |
| `ALTITUDE_M` | Your altitude in metres. The forecast depends on it. |
| `TZ_POSIX` | Your time zone (examples are in the file) |

`station_config.h` is git-ignored, so your Wi-Fi password is never committed.

Plug in the board, then run:

```bash
pio run -e nodemcu -t upload        # plain NodeMCU (no display)
pio run -e nodemcu_oled -t upload   # ideaspark board with the 0.96" OLED
pio device monitor                  # shows the board's log (speed 115200), Ctrl+C to quit
```

After this first USB upload you can also flash over Wi-Fi: set `OTA_PASSWORD` in `station_config.h`, `export WEATHER_OTA_PASSWORD=<same value>`, then `pio run -e nodemcu_ota -t upload`. See the README's *Flashing over Wi-Fi* section.

**In VS Code** you can use the buttons on the bottom bar instead: ✓ build, → upload, 🔌 serial monitor. To build for the OLED board there, pick the `env:nodemcu_oled` environment in the bottom bar first.

### What you should see

The serial log shows:
- whether each sensor was found (`BMP180=ok BH1750=ok`)
- the board's Wi-Fi IP address and its web address, e.g. `http://weather-esp.local/`
- a reading every 30 s and an upload to the server every 5 min

Open `http://weather-esp.local/` (or the IP) in a browser on the same Wi-Fi to see the forecast the board calculates itself. On Windows, `.local` names may not resolve; use the IP address instead.

---

## 4. Optional: run the server on the laptop

Pick one:

- **[Docker Desktop](https://www.docker.com/products/docker-desktop/)**:
  ```bash
  cd electonics/weatherstation/server
  cp .env.example .env        # set DEVICE_API_KEYS, TZ_NAME, LOCATION
  docker compose up -d --build
  ```
- **Python 3.10 or newer**:
  ```bash
  cd electonics/weatherstation/server
  python -m venv .venv
  .venv\Scripts\activate          # Windows
  # source .venv/bin/activate     # macOS / Linux
  pip install -r requirements.txt
  DEVICE_API_KEYS=change-me-device-key TZ_NAME=Europe/Athens LOCATION=Athens uvicorn app.main:app --host 0.0.0.0 --port 8000
  ```
  On Windows PowerShell, set the variables first: `$env:DEVICE_API_KEYS="change-me-device-key"; $env:TZ_NAME="Europe/Athens"; $env:LOCATION="Athens"`. Then run `uvicorn app.main:app --host 0.0.0.0 --port 8000`.

Then open `http://localhost:8000/` for the dashboard.

If the server runs on the laptop:
- In `station_config.h`, set `SERVER_URL` to the **laptop's IP address on your network** (e.g. `http://192.168.1.25:8000`), not `localhost`. To the ESP, `localhost` means the ESP itself.
- Allow incoming connections on **port 8000** in the laptop's firewall. Windows asks the first time the server starts: choose *Private networks*.
- The laptop must be on and awake for the station to upload. For a permanent setup, run the server on an always-on machine (a Raspberry Pi, NAS or small VPS).

No hardware yet? `python tools/simulate_device.py --url http://localhost:8000 --key change-me-device-key --days 14` fills the server with realistic fake data.

---

## 5. Troubleshooting

| Problem | Fix |
|---|---|
| Upload says *no serial port* or *could not open port* | Check the driver (step 1) and try another cable or USB port. Close any other program using the port, including a second serial monitor. |
| *Failed to connect to ESP8266: Timed out* | Hold the **FLASH** button on the board while the upload starts, and release it when it says "Connecting…". |
| A sensor shows as `MISSING` in the log | Solder the sensor pin headers (they come unsoldered in the kit) and check the wiring against [`docs/wiring-nodemcu.png`](docs/wiring-nodemcu.png) or [`docs/wiring-oled-board.png`](docs/wiring-oled-board.png). Power the sensors from **3V3**. |
| Temperature/humidity `nan` | The DHT11 data wire must be on **D7**. Check the module's `+` and `-` pins aren't swapped. |
| `wifi: not connected` | Use a 2.4 GHz network, and check the SSID and password (they're case-sensitive). |
| `upload … -> HTTP -1` or `HTTP 401` | -1 means the server can't be reached: check `SERVER_URL`, the firewall, and that the server is running. 401 means the API key doesn't match the server's `DEVICE_API_KEYS`. |
| Build warning `station_config.h not found` | The firmware was built with the example settings (placeholder Wi-Fi). Do the `cp include/station_config.example.h include/station_config.h` step, edit the file, and upload again. |

More on the hardware, the server and how the forecast works: [README.md](README.md).
