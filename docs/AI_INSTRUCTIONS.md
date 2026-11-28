# Board Database — instructions for AI agents

This folder holds a small database of electronic boards (dev boards, modules, sensors, drivers…)
and an Android-installable web app that displays it.

- **Database:** `docs/data/boards.csv` — one row per board.
- **Photos:** `docs/data/photos/<id>.jpg`.
- **App:** `docs/index.html` (it reads the CSV; you never need to edit the app to add boards).

## Your task when the user sends a board photo

1. **Identify the board.** Read the silkscreen, chip markings, logos, connectors and header labels.
   If the user tells you the name, trust that over your guess.
2. **Pick an `id`.** Lowercase with dashes, e.g. `esp32-devkitc-v4`, `hc-sr04`, `l298n-motor-driver`.
   Before adding, check if a row with that id (or the same board under another id) already exists.
   If it exists, **update that row**. Do not duplicate it.
3. **Save the photo** (when you can write files) as `docs/data/photos/<id>.jpg` and set `photo` to `photos/<id>.jpg`.
   The path is relative to the CSV file.
4. **Write the row** into `docs/data/boards.csv` following the schema below. Keep the header line unchanged,
   and keep the other rows untouched.
5. **Validate** (when you can run code): `python3 docs/tools/validate.py`. It must print `OK`.
6. **Commit** with a message like `boards: add esp32-devkitc-v4`.

If you **cannot write files** (for example Gemini in a chat), reply with **only** a CSV block. It should hold
the header line and the one new or updated row. The user pastes it into the app via **Menu → Paste AI output**.

## CSV schema

Header (exact, in this order):

```
id,name,manufacturer,category,mcu,voltage,description,usage,pinout,specs,interfaces,tags,photo,datasheet,notes,updated
```

| Column | Content |
|---|---|
| `id` | Unique slug, lowercase-with-dashes. Required. |
| `name` | Common board name, e.g. `Arduino Nano`. Required. |
| `manufacturer` | Maker or brand, or `Generic` for clone modules. |
| `category` | Prefer one of: `Microcontroller board`, `Wi-Fi/Bluetooth development board`, `Single-board computer`, `Sensor module`, `Display`, `Motor driver`, `Power module`, `Communication module`, `Relay module`, `Audio module`, `Other`. |
| `mcu` | Main chip(s), e.g. `ATmega328P`, `ESP32-WROOM-32`, `L298N`. |
| `voltage` | Logic level and supply, e.g. `3.3V logic; 5V via USB`. |
| `description` | 1–3 sentences on what the board is. |
| `usage` | Typical uses and how it is used in projects. |
| `pinout` | **One pin per line**: `PIN \| Function \| Notes`. List header pins in physical order. Group power pins. |
| `specs` | One per line: `Key: Value` (clock, memory, max current, ranges, size…). |
| `interfaces` | Separated by `; ` e.g. `UART; I2C; SPI; USB-C`. |
| `tags` | Separated by `; `, lowercase. |
| `photo` | `photos/<id>.jpg`, or a full image URL, or empty. |
| `datasheet` | Official docs/datasheet URL if known, otherwise empty. Do not make up URLs. |
| `notes` | Warnings (e.g. "5V on pins will damage it"), clone differences, identification confidence, anything unclear. |
| `updated` | Date of the change, `YYYY-MM-DD`. |

### CSV formatting rules

- Use standard CSV (RFC 4180). Any field containing a comma, a double quote or a line break **must**
  be wrapped in double quotes. A double quote inside a field is written twice (`""`).
- `pinout` and `specs` hold line breaks inside one quoted field. This is normal.
- Leave a field empty rather than guess. Never invent pins or specs. Put doubts in `notes`.
- Use UTF-8 and do not add a BOM.

### Example row

```csv
id,name,manufacturer,category,mcu,voltage,description,usage,pinout,specs,interfaces,tags,photo,datasheet,notes,updated
hc-sr04,HC-SR04 Ultrasonic Sensor,Generic,Sensor module,,5V,"Ultrasonic distance sensor measuring 2–400 cm using a 40 kHz transmitter and receiver.","Obstacle detection, distance measurement, level sensing with Arduino/ESP32.","VCC | 5V supply |
Trig | Trigger input | 10 µs high pulse starts a measurement
Echo | Echo output | Pulse width = round-trip time; 5V level, divide down for 3.3V MCUs
GND | Ground |","Range: 2–400 cm
Resolution: ~3 mm
Current: ~15 mA
Measuring angle: ~15°",GPIO (pulse),ultrasonic; distance; sensor,photos/hc-sr04.jpg,,"Echo is 5V — use a voltage divider on ESP32/3.3V boards",2026-11-28
```

## Prompt the user can paste into Gemini

The app has the same prompt built in under **Menu → AI prompt** (with a Copy button):

> You are filling an electronics board database. Look at the attached photo(s) of an electronic board/module
> and identify it. Return ONLY a CSV block with this exact header and ONE data row:
> `id,name,manufacturer,category,mcu,voltage,description,usage,pinout,specs,interfaces,tags,photo,datasheet,notes,updated`
> Pinout: one pin per line as `PIN | Function | Notes`. Specs: one per line as `Key: Value`.
> Interfaces and tags separated by `;`. Photo: `photos/<id>.jpg`. Quote fields that contain commas, quotes or
> line breaks. Leave unknown fields empty and explain in notes. Do not invent pins.
