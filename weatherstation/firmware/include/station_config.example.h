// Copy this file to `station_config.h` (same folder) and edit it.
// `station_config.h` is git-ignored so your Wi-Fi password and API key stay local.
#pragma once

// ---------------- Wi-Fi ----------------
#define WIFI_SSID      "your-wifi"
#define WIFI_PASSWORD  "your-wifi-password"
#define HOSTNAME       "weather-esp"        // -> http://weather-esp.local/

// ---------------- Backend --------------
// Base URL of the server (no trailing slash). http:// or https://
#define SERVER_URL     "http://192.168.1.10:8000"
#define DEVICE_ID      "esp-garden"
#define DEVICE_API_KEY "change-me-device-key"   // must be in the server's DEVICE_API_KEYS

// ---------------- OTA (Wi-Fi flashing) ----------------
// Password for `pio run -e nodemcu_ota -t upload`. Export the same value as
// WEATHER_OTA_PASSWORD in your shell before uploading.
#define OTA_PASSWORD   "change-me-ota-password"

// ---------------- Location -------------
// Altitude of the station in metres: needed to convert station pressure to
// sea-level pressure (the forecast relies on it). Look it up on a map.
#define ALTITUDE_M     100.0f
#define NORTHERN_HEMISPHERE true
// POSIX TZ string, examples:
//   "UTC0"
//   "EET-2EEST,M3.5.0/3,M10.5.0/4"   (Athens, Helsinki, Sofia)
//   "CET-1CEST,M3.5.0,M10.5.0/3"     (Berlin, Paris, Rome)
//   "GMT0BST,M3.5.0/1,M10.5.0"       (London)
//   "EST5EDT,M3.2.0,M11.1.0"         (New York)
#define TZ_POSIX       "UTC0"
#define NTP_SERVER_1   "pool.ntp.org"
#define NTP_SERVER_2   "time.google.com"

// ---------------- Timing ---------------
#define SAMPLE_INTERVAL_S   30     // read sensors
#define UPLOAD_INTERVAL_S   300    // average + send to the server
#define FORECAST_DAYS       5      // 1..5

// ---------------- Pins -----------------
// Plain NodeMCU / ESP-12E dev board (no display): I2C on D2 (SDA) / D1 (SCL).
// The ideaspark board WITH the 0.96" OLED wires the OLED to D6 (SDA) / D5 (SCL);
// use the `nodemcu_oled` PlatformIO env, which overrides these via build flags.
#ifndef I2C_SDA_PIN
#define I2C_SDA_PIN    D2   // GPIO4
#endif
#ifndef I2C_SCL_PIN
#define I2C_SCL_PIN    D1   // GPIO5
#endif
#define DHT_PIN        D7   // GPIO13 (avoid D3/D4/D8: boot-strapping pins)
#define DHT_TYPE       DHT11

// Which sensor provides the "temperature" value. The BMP180 has 0.1 degC
// resolution, the DHT11 only 1 degC. Set to false to use the DHT11.
#define USE_BMP_TEMPERATURE true

// Optional constant corrections after comparing with a reference thermometer
#define TEMP_OFFSET_C  0.0f
#define HUM_OFFSET_PCT 0.0f
