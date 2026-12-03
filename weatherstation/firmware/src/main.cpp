// ESP8266 weather station
//  - reads DHT11 (temp/humidity), BMP180 (pressure/temp), BH1750 (light)
//  - keeps 7 days of hourly averages in RAM + LittleFS
//  - computes a local 1..5 day forecast (lib/forecast)
//  - pushes readings + forecast to the backend (with an offline queue)
//  - serves a small web page with the forecast on http://<HOSTNAME>.local/

#include <Arduino.h>
#include <ArduinoJson.h>
#include <BH1750.h>
#include <Adafruit_BMP085.h>
#include <DHT.h>
#include <ESP8266HTTPClient.h>
#include <ESP8266WebServer.h>
#include <ESP8266WiFi.h>
#include <ESP8266mDNS.h>
#include <ArduinoOTA.h>
#include <ESP8266Ping.h>
#include <LittleFS.h>
#include <WiFiClientSecureBearSSL.h>
#include <Wire.h>
#include <time.h>
#include <sys/time.h>

#if __has_include("station_config.h")
#include "station_config.h"
#else
#warning "include/station_config.h not found - using station_config.example.h (copy and edit it!)"
#include "station_config.example.h"
#endif

#ifndef OTA_PASSWORD  // older station_config.h without the OTA block
#define OTA_PASSWORD "change-me-ota-password"
#endif

#include "forecast.h"
#include "web_ui.h"

#ifdef USE_OLED
#include <SSD1306Wire.h>
SSD1306Wire oled(0x3c, I2C_SDA_PIN, I2C_SCL_PIN);
#endif

#define FW_VERSION "1.2.0"

// ---------------------------------------------------------------------------
// State
// ---------------------------------------------------------------------------
static DHT dht(DHT_PIN, DHT_TYPE);
static Adafruit_BMP085 bmp;
static BH1750 lightMeter;
static bool hasBmp = false, hasLight = false;

static ESP8266WebServer web(80);

struct Accum {
  float t = 0, h = 0, p = 0, lux = 0;
  int nt = 0, nh = 0, np = 0, nl = 0;
  void add(float vt, float vh, float vp, float vl) {
    if (!isnan(vt)) { t += vt; nt++; }
    if (!isnan(vh)) { h += vh; nh++; }
    if (!isnan(vp)) { p += vp; np++; }
    if (vl >= 0) { lux += vl; nl++; }
  }
  float at() const { return nt ? t / nt : NAN; }
  float ah() const { return nh ? h / nh : NAN; }
  float ap() const { return np ? p / np : NAN; }   // station pressure
  float al() const { return nl ? lux / nl : -1; }
  bool empty() const { return !nt && !nh && !np && !nl; }
  void reset() { *this = Accum(); }
};

static Accum uploadAcc, hourAcc;
static uint32_t hourAccStart = 0;  // UTC hour start of hourAcc

// Latest instantaneous reading
static float curT = NAN, curH = NAN, curP = NAN, curPsea = NAN, curLux = -1;

// Hourly history ring buffer (oldest first when unrolled)
static const int HIST_LEN = 168;  // 7 days
static wx::HourlySample hist[HIST_LEN];
static int histCount = 0, histHead = 0;  // head = next write position
static const char* HIST_FILE = "/hist.bin";
static const uint32_t HIST_MAGIC = 0x57580001;

// Offline upload queue
struct QueuedReading {
  uint32_t ts;
  float t, h, p, psea, lux;
};
static const int QUEUE_LEN = 96;  // 8 h at 5 min
static QueuedReading queue[QUEUE_LEN];
static int qCount = 0, qHead = 0;

static wx::ForecastResult fc;
static bool fcValid = false;
static uint32_t lastSample = 0, lastUpload = 0;
static bool seededFromServer = false;

// ---------------------------------------------------------------------------
// Time helpers
// ---------------------------------------------------------------------------
static bool timeValid() { return time(nullptr) > 1700000000; }

static int32_t tzOffsetSeconds() {
  time_t now = time(nullptr);
  struct tm lt, gt;
  localtime_r(&now, &lt);
  gmtime_r(&now, &gt);
  int32_t off = (lt.tm_hour - gt.tm_hour) * 3600 + (lt.tm_min - gt.tm_min) * 60;
  if (lt.tm_yday != gt.tm_yday) {
    bool ahead = (lt.tm_year > gt.tm_year) ||
                 (lt.tm_year == gt.tm_year && lt.tm_yday > gt.tm_yday);
    off += ahead ? 86400 : -86400;
  }
  return off;
}

// ---------------------------------------------------------------------------
// History
// ---------------------------------------------------------------------------
static const wx::HourlySample& histAt(int i) {  // 0 = oldest
  int start = (histHead - histCount + HIST_LEN) % HIST_LEN;
  return hist[(start + i) % HIST_LEN];
}

static void histPush(const wx::HourlySample& s) {
  // keep chronological order; replace if same hour already present
  if (histCount > 0) {
    const wx::HourlySample& last = histAt(histCount - 1);
    if (s.ts == last.ts) {
      hist[(histHead - 1 + HIST_LEN) % HIST_LEN] = s;
      return;
    }
    if (s.ts < last.ts) return;
  }
  hist[histHead] = s;
  histHead = (histHead + 1) % HIST_LEN;
  if (histCount < HIST_LEN) histCount++;
}

static void histSave() {
  File f = LittleFS.open(HIST_FILE, "w");
  if (!f) return;
  f.write((const uint8_t*)&HIST_MAGIC, 4);
  int32_t n = histCount;
  f.write((const uint8_t*)&n, 4);
  for (int i = 0; i < histCount; i++) f.write((const uint8_t*)&histAt(i), sizeof(wx::HourlySample));
  f.close();
}

static void histLoad() {
  File f = LittleFS.open(HIST_FILE, "r");
  if (!f) return;
  uint32_t magic = 0;
  int32_t n = 0;
  f.read((uint8_t*)&magic, 4);
  f.read((uint8_t*)&n, 4);
  if (magic != HIST_MAGIC || n < 0 || n > HIST_LEN) { f.close(); return; }
  for (int i = 0; i < n; i++) {
    wx::HourlySample s;
    if (f.read((uint8_t*)&s, sizeof(s)) != sizeof(s)) break;
    histPush(s);
  }
  f.close();
  Serial.printf("history: loaded %d hours from flash\n", histCount);
}

static void histDropOld() {
  // On boot, discard samples older than the buffer span (device was off for days)
  if (!timeValid() || histCount == 0) return;
  uint32_t now = time(nullptr);
  if (histAt(histCount - 1).ts + HIST_LEN * 3600u < now) {
    histCount = 0;
    histHead = 0;
  }
}

// ---------------------------------------------------------------------------
// Sensors
// ---------------------------------------------------------------------------
static void readSensors() {
  float tDht = dht.readTemperature();
  float h = dht.readHumidity();
  float tBmp = NAN, p = NAN;
  if (hasBmp) {
    tBmp = bmp.readTemperature();
    p = bmp.readPressure() / 100.0f;
    if (p < 300 || p > 1100) p = NAN;
  }
  float lux = -1;
  if (hasLight) {
    lux = lightMeter.readLightLevel();
    if (lux < 0) lux = -1;
  }
  float t = (USE_BMP_TEMPERATURE && !isnan(tBmp)) ? tBmp : tDht;
  if (isnan(t)) t = isnan(tDht) ? tBmp : tDht;
  if (!isnan(t)) t += TEMP_OFFSET_C;
  if (!isnan(h)) h = constrain(h + HUM_OFFSET_PCT, 0.0f, 100.0f);

  curT = t;
  curH = h;
  curP = p;
  curPsea = isnan(p) ? NAN : wx::seaLevelPressure(p, ALTITUDE_M);
  curLux = lux;

  uploadAcc.add(t, h, p, lux);

  if (timeValid()) {
    uint32_t hourStart = (uint32_t)time(nullptr) / 3600u * 3600u;
    if (hourAccStart != 0 && hourStart != hourAccStart && !hourAcc.empty()) {
      wx::HourlySample s;
      s.ts = hourAccStart;
      s.t = hourAcc.at();
      s.h = hourAcc.ah();
      float ps = hourAcc.ap();
      s.p = isnan(ps) ? NAN : wx::seaLevelPressure(ps, ALTITUDE_M);
      s.lux = hourAcc.al();
      histPush(s);
      histSave();
      hourAcc.reset();
    }
    if (hourStart != hourAccStart) hourAccStart = hourStart;
    hourAcc.add(t, h, p, lux);
  }

  Serial.printf("T=%.1fC H=%.0f%% P=%.1fhPa (sea %.1f) L=%.0flx\n", t, h, p, curPsea, lux);
}

// ---------------------------------------------------------------------------
// Forecast
// ---------------------------------------------------------------------------
static wx::HourlySample* histLinear() {
  // temporary linear copy (oldest first) for the forecaster
  static wx::HourlySample lin[HIST_LEN];
  for (int i = 0; i < histCount; i++) lin[i] = histAt(i);
  return lin;
}

static void updateForecast() {
  wx::ForecastInput in;
  in.hist = histLinear();
  in.n = histCount;
  in.nowTs = timeValid() ? (uint32_t)time(nullptr)
                         : (histCount ? histAt(histCount - 1).ts + 3600 : 0);
  in.tzOffsetSec = timeValid() ? tzOffsetSeconds() : 0;
  in.tNow = curT;
  in.hNow = curH;
  in.pNow = curPsea;
  in.luxNow = curLux;
  in.northern = NORTHERN_HEMISPHERE;
  fcValid = wx::computeForecast(in, FORECAST_DAYS, fc);
}

static float r1(float v) { return roundf(v * 10.0f) / 10.0f; }

static void forecastToJson(JsonObject o) {
  o["source"] = "device";
  o["generated_at"] = (uint32_t)time(nullptr);
  o["history_hours"] = fc.historyHours;
  JsonObject n = o["now"].to<JsonObject>();
  n["pressure"] = r1(fc.now.pressure);
  if (isnan(fc.now.trend3h)) n["trend_3h"] = nullptr;
  else n["trend_3h"] = r1(fc.now.trend3h);
  n["trend"] = wx::trendName(fc.now.trend);
  n["zambretti"] = String(fc.now.letter);
  n["text"] = wx::zambrettiText(fc.now.letter);
  n["condition"] = wx::conditionName(fc.now.cond);
  n["sky"] = wx::skyName(fc.now.sky);
  JsonArray days = o["days"].to<JsonArray>();
  for (int i = 0; i < fc.nDays; i++) {
    const wx::DayForecast& d = fc.days[i];
    JsonObject j = days.add<JsonObject>();
    j["day"] = d.day;
    j["t_min"] = r1(d.tMin);
    j["t_max"] = r1(d.tMax);
    j["humidity"] = roundf(d.humidity);
    j["pressure"] = r1(d.pressure);
    j["rain_prob"] = roundf(d.rainProb * 100.0f) / 100.0f;
    j["condition"] = wx::conditionName(d.cond);
    j["zambretti"] = String(d.letter);
    j["text"] = wx::zambrettiText(d.letter);
    j["confidence"] = d.confidence;
  }
}

// ---------------------------------------------------------------------------
// Networking
// ---------------------------------------------------------------------------
static bool httpBegin(HTTPClient& http, std::unique_ptr<WiFiClient>& client, const String& url) {
  if (url.startsWith("https://")) {
    auto* sc = new BearSSL::WiFiClientSecure();
    sc->setInsecure();  // TODO: pin the server certificate fingerprint for production
    sc->setBufferSizes(1024, 1024);
    client.reset(sc);
  } else {
    client.reset(new WiFiClient());
  }
  http.setTimeout(10000);
  return http.begin(*client, url);
}

static void queuePush(const QueuedReading& r) {
  queue[qHead] = r;
  qHead = (qHead + 1) % QUEUE_LEN;
  if (qCount < QUEUE_LEN) qCount++;  // oldest is overwritten when full
}

// Unsent readings survive a watchdog restart: saved just before ESP.restart(),
// loaded (and the file removed) at boot.
static const char* QUEUE_FILE = "/queue.bin";

static void queueSave() {
  File f = LittleFS.open(QUEUE_FILE, "w");
  if (!f) return;
  int start = (qHead - qCount + QUEUE_LEN) % QUEUE_LEN;
  for (int i = 0; i < qCount; i++)
    f.write((const uint8_t*)&queue[(start + i) % QUEUE_LEN], sizeof(QueuedReading));
  f.close();
}

static void queueLoad() {
  File f = LittleFS.open(QUEUE_FILE, "r");
  if (!f) return;
  QueuedReading r;
  while (f.read((uint8_t*)&r, sizeof(r)) == sizeof(r)) queuePush(r);
  f.close();
  LittleFS.remove(QUEUE_FILE);
  if (qCount) Serial.printf("queue: restored %d unsent readings\n", qCount);
}

static void maybeSetClockFromServer(JsonDocument& resp) {
  if (timeValid()) return;
  uint32_t st = resp["server_time"] | 0u;
  if (st > 1700000000u) {
    struct timeval tv = {(time_t)st, 0};
    settimeofday(&tv, nullptr);
    Serial.println("clock set from server");
  }
}

static bool uploadQueue() {
  if (WiFi.status() != WL_CONNECTED || qCount == 0) return false;

  JsonDocument doc;
  doc["device_id"] = DEVICE_ID;
  JsonArray arr = doc["readings"].to<JsonArray>();
  int start = (qHead - qCount + QUEUE_LEN) % QUEUE_LEN;
  int n = qCount < 24 ? qCount : 24;  // at most 24 per request
  for (int i = 0; i < n; i++) {
    const QueuedReading& q = queue[(start + i) % QUEUE_LEN];
    JsonObject r = arr.add<JsonObject>();
    if (q.ts) r["ts"] = q.ts;
    if (!isnan(q.t)) r["temperature"] = r1(q.t);
    if (!isnan(q.h)) r["humidity"] = r1(q.h);
    if (!isnan(q.p)) r["pressure"] = r1(q.p);
    if (!isnan(q.psea)) r["pressure_sea"] = r1(q.psea);
    if (q.lux >= 0) r["lux"] = roundf(q.lux);
  }
  if (fcValid && n == qCount) forecastToJson(doc["forecast"].to<JsonObject>());
  JsonObject st = doc["status"].to<JsonObject>();
  st["fw"] = FW_VERSION;
  st["rssi"] = WiFi.RSSI();
  st["uptime_s"] = millis() / 1000;
  st["free_heap"] = ESP.getFreeHeap();
  st["altitude_m"] = ALTITUDE_M;

  String body;
  serializeJson(doc, body);

  HTTPClient http;
  std::unique_ptr<WiFiClient> client;
  if (!httpBegin(http, client, String(SERVER_URL) + "/api/readings")) return false;
  http.addHeader("Content-Type", "application/json");
  http.addHeader("X-API-Key", DEVICE_API_KEY);
  int code = http.POST(body);
  bool ok = code >= 200 && code < 300;
  if (ok) {
    JsonDocument resp;
    if (!deserializeJson(resp, http.getString())) maybeSetClockFromServer(resp);
    qCount -= n;
  }
  Serial.printf("upload %d readings -> HTTP %d (%d still queued)\n", n, code, qCount);
  http.end();
  return ok;
}

// Pull hourly history from the server after a reflash / flash wipe.
static void seedHistoryFromServer() {
  seededFromServer = true;
  if (histCount >= 24 || WiFi.status() != WL_CONNECTED) return;
  HTTPClient http;
  std::unique_ptr<WiFiClient> client;
  String url = String(SERVER_URL) + "/api/devices/" + DEVICE_ID + "/hourly?hours=" + HIST_LEN;
  if (!httpBegin(http, client, url)) return;
  http.addHeader("X-API-Key", DEVICE_API_KEY);
  int code = http.GET();
  if (code == 200) {
    JsonDocument doc;
    if (!deserializeJson(doc, http.getStream())) {
      JsonArray ts = doc["ts"], t = doc["t"], h = doc["h"], p = doc["p"], l = doc["l"];
      int added = 0;
      for (size_t i = 0; i < ts.size(); i++) {
        wx::HourlySample s;
        s.ts = ts[i].as<uint32_t>();
        s.t = t[i].isNull() ? NAN : t[i].as<float>();
        s.h = h[i].isNull() ? NAN : h[i].as<float>();
        s.p = p[i].isNull() ? NAN : p[i].as<float>();
        s.lux = l[i].isNull() ? -1 : l[i].as<float>();
        if (histCount == 0 || s.ts > histAt(histCount - 1).ts) {
          histPush(s);
          added++;
        }
      }
      if (added) histSave();
      Serial.printf("history: seeded %d hours from server\n", added);
    }
  } else {
    Serial.printf("history seed: HTTP %d\n", code);
  }
  http.end();
}

// ---------------------------------------------------------------------------
// Web server (on-device UI)
// ---------------------------------------------------------------------------
static void handleForecastJson() {
  JsonDocument doc;
  doc["device_id"] = DEVICE_ID;
  doc["server_url"] = SERVER_URL;
  doc["time_valid"] = timeValid();
  JsonObject c = doc["current"].to<JsonObject>();
  if (!isnan(curT)) c["temperature"] = r1(curT);
  if (!isnan(curH)) c["humidity"] = r1(curH);
  if (!isnan(curP)) c["pressure"] = r1(curP);
  if (!isnan(curPsea)) c["pressure_sea"] = r1(curPsea);
  c["lux"] = curLux < 0 ? -1 : roundf(curLux);
  if (fcValid) {
    forecastToJson(doc.as<JsonObject>());
  } else {
    doc["generated_at"] = (uint32_t)time(nullptr);
    doc["history_hours"] = histCount;
  }
  String out;
  serializeJson(doc, out);
  web.sendHeader("Access-Control-Allow-Origin", "*");
  web.send(200, "application/json", out);
}

static void setupWeb() {
  web.on("/", HTTP_GET, [] { web.send_P(200, "text/html", INDEX_HTML); });
  web.on("/api/forecast", HTTP_GET, handleForecastJson);
  web.on("/api/current", HTTP_GET, handleForecastJson);
  web.onNotFound([] { web.send(404, "text/plain", "not found"); });
  web.begin();
}

#ifdef USE_OLED
static void drawOled() {
  static const char* SHORT[] = {"Sun", "P.cld", "Cloud", "Shwr", "Rain", "Storm"};
  oled.clear();
  oled.setFont(ArialMT_Plain_16);
  oled.setTextAlignment(TEXT_ALIGN_LEFT);
  oled.drawString(0, 0, isnan(curT) ? String("--") : String(curT, 1) + "C");
  oled.setFont(ArialMT_Plain_10);
  oled.drawString(70, 0, isnan(curH) ? String("--%") : String((int)curH) + "%");
  oled.drawString(70, 10, isnan(curPsea) ? String("--") : String((int)roundf(curPsea)) + "hPa");
  if (fcValid) {
    oled.drawString(0, 20, wx::zambrettiText(fc.now.letter));
    for (int i = 0; i < fc.nDays && i < 3; i++) {
      int x = i * 43;
      oled.drawString(x, 34, String("+") + fc.days[i].day + " " + SHORT[fc.days[i].cond]);
      oled.drawString(x, 46, String((int)roundf(fc.days[i].tMax)) + "/" +
                                 String((int)roundf(fc.days[i].tMin)));
    }
  }
  oled.drawString(0, 54, WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : "no wifi");
  oled.display();
}
#endif

// ---------------------------------------------------------------------------
// Wi-Fi watchdog. The board restarts when
//  - Wi-Fi has been disconnected for WIFI_RESTART_AFTER_S, or
//  - it says it is connected but the router has stopped answering pings
//    (checked every GW_PING_EVERY_S, restart after GW_PING_FAILS misses in a row).
// After a restart the same rules apply, so it keeps retrying about once a minute
// until Wi-Fi is back. The ping check only arms once the router has answered at
// least once, so a router that ignores pings never causes restarts.
#ifndef WIFI_RESTART_AFTER_S
#define WIFI_RESTART_AFTER_S 60
#endif
#define GW_PING_EVERY_S 60
#define GW_PING_FAILS   3

static uint32_t wifiLostAt = 0, lastGwPing = 0;
static uint8_t gwPingFails = 0;
static bool gwPingArmed = false;

static void watchdogRestart(const char* why) {
  Serial.printf("watchdog: %s -> restarting\n", why);
  histSave();
  queueSave();
  delay(200);
  ESP.restart();
}

static void wifiWatchdog(uint32_t now) {
  if (WiFi.status() != WL_CONNECTED) {
    gwPingFails = 0;
    if (!wifiLostAt) {
      wifiLostAt = now ? now : 1;
      Serial.printf("wifi: lost, restarting in %d s unless it comes back\n", WIFI_RESTART_AFTER_S);
    } else if (now - wifiLostAt >= WIFI_RESTART_AFTER_S * 1000UL) {
      watchdogRestart("wifi down");
    }
    return;
  }
  if (wifiLostAt) Serial.println("wifi: back");
  wifiLostAt = 0;

  if (now - lastGwPing < GW_PING_EVERY_S * 1000UL) return;
  lastGwPing = now;
  if (Ping.ping(WiFi.gatewayIP(), 2)) {
    gwPingArmed = true;
    gwPingFails = 0;
  } else if (gwPingArmed && ++gwPingFails >= GW_PING_FAILS) {
    watchdogRestart("router not answering");
  }
}

// ---------------------------------------------------------------------------
// Over-the-air updates: `pio run -e nodemcu_ota -t upload` (see platformio.ini)
static void setupOta() {
  ArduinoOTA.setHostname(HOSTNAME);  // reuses the mDNS responder started above
  ArduinoOTA.setPassword(OTA_PASSWORD);
  ArduinoOTA.onStart([]() {
    histSave();
    LittleFS.end();
    Serial.println("ota: start");
  });
  ArduinoOTA.onEnd([]() { Serial.println("ota: done, rebooting"); });
  ArduinoOTA.onError([](ota_error_t e) {
    Serial.printf("ota: error %u\n", e);
    LittleFS.begin();
  });
  ArduinoOTA.begin(false);  // false: MDNS.begin() was already called
}

// ---------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.printf("\nweather station fw %s (%s)\n", FW_VERSION, DEVICE_ID);

  Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
#ifdef USE_OLED
  oled.init();
  oled.flipScreenVertically();
  oled.drawString(0, 0, "Weather station");
  oled.display();
#endif
  dht.begin();
  hasBmp = bmp.begin();
  hasLight = lightMeter.begin(BH1750::CONTINUOUS_HIGH_RES_MODE);
  Serial.printf("sensors: BMP180=%s BH1750=%s\n", hasBmp ? "ok" : "MISSING",
                hasLight ? "ok" : "MISSING");

  if (!LittleFS.begin()) {
    LittleFS.format();
    LittleFS.begin();
  }
  histLoad();
  queueLoad();

  WiFi.mode(WIFI_STA);
  WiFi.hostname(HOSTNAME);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  configTime(TZ_POSIX, NTP_SERVER_1, NTP_SERVER_2);

  uint32_t t0 = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - t0 < 20000) delay(250);
  if (WiFi.status() == WL_CONNECTED) {
    Serial.printf("wifi: %s  http://%s.local/\n", WiFi.localIP().toString().c_str(), HOSTNAME);
    t0 = millis();
    while (!timeValid() && millis() - t0 < 10000) delay(200);
  } else {
    Serial.println("wifi: not connected yet, will keep retrying");
  }
  MDNS.begin(HOSTNAME);
  setupWeb();
  setupOta();

  histDropOld();
  readSensors();
  updateForecast();
  lastSample = lastUpload = millis();
}

void loop() {
  ArduinoOTA.handle();
  web.handleClient();
  MDNS.update();

  uint32_t now = millis();
  wifiWatchdog(now);
  if (!seededFromServer && WiFi.status() == WL_CONNECTED && timeValid()) {
    seedHistoryFromServer();
    updateForecast();
  }

  if (now - lastSample >= SAMPLE_INTERVAL_S * 1000UL) {
    lastSample = now;
    readSensors();
#ifdef USE_OLED
    drawOled();
#endif
  }

  if (now - lastUpload >= UPLOAD_INTERVAL_S * 1000UL) {
    lastUpload = now;
    if (!uploadAcc.empty()) {
      QueuedReading q;
      q.ts = timeValid() ? (uint32_t)time(nullptr) : 0;
      q.t = uploadAcc.at();
      q.h = uploadAcc.ah();
      q.p = uploadAcc.ap();
      q.psea = isnan(q.p) ? NAN : wx::seaLevelPressure(q.p, ALTITUDE_M);
      q.lux = uploadAcc.al();
      uploadAcc.reset();
      // readings without a timestamp only make sense if sent right away
      if (q.ts || WiFi.status() == WL_CONNECTED) queuePush(q);
    }
    updateForecast();
    // drain the backlog a few batches at a time
    for (int i = 0; i < 4 && qCount > 0; i++) {
      if (!uploadQueue()) break;
      web.handleClient();
    }
  }
}
