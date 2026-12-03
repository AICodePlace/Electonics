// Local multi-day weather forecaster.
//
// Pure C++ (no Arduino dependencies) so it can be unit-tested on the host
// with `pio test -e native`. The server (server/app/forecast.py) contains a
// line-by-line Python port of the same algorithm; keep the two in sync.
//
// Inputs are hourly averages of temperature, humidity, sea-level pressure and
// light, oldest first. The forecaster combines:
//   * Zambretti (barometric pressure + 3 h tendency) for the short term,
//   * a damped-trend / mean-reverting pressure projection for days 1..N,
//   * a diurnal temperature model (recent daily min/max + damped drift),
//     modulated by the projected pressure (high pressure -> wider range).
//
// NOTE: with only local sensors no method can forecast 3-5 days accurately.
// Every day carries a `confidence` (0-100) that drops with lead time and
// with short history.
#pragma once

#include <stdint.h>

namespace wx {

static const int MAX_DAYS = 5;

enum Condition : uint8_t {
  COND_SUNNY = 0,
  COND_PARTLY_CLOUDY,
  COND_CLOUDY,
  COND_SHOWERS,
  COND_RAIN,
  COND_STORM,
};

enum Trend : int8_t { TREND_FALLING = -1, TREND_STEADY = 0, TREND_RISING = 1 };

enum Sky : uint8_t { SKY_UNKNOWN = 0, SKY_CLEAR, SKY_PARTLY, SKY_OVERCAST, SKY_NIGHT };

struct HourlySample {
  uint32_t ts;    // UTC epoch seconds (start of the hour)
  float t;        // degC
  float h;        // %RH
  float p;        // hPa, sea-level adjusted
  float lux;      // lx (negative = no light sensor)
};

struct ForecastInput {
  const HourlySample* hist;  // oldest first, may contain gaps
  int n;
  uint32_t nowTs;            // UTC epoch seconds
  int32_t tzOffsetSec;       // local time = UTC + tzOffsetSec
  float tNow, hNow, pNow;    // current readings (pNow = sea-level hPa)
  float luxNow;              // negative if unavailable
  bool northern;             // hemisphere (season for Zambretti)
};

struct ShortTerm {
  float pressure;
  float trend3h;      // hPa over the last 3 h (NAN if unknown)
  Trend trend;
  char letter;        // Zambretti letter A..Z
  Condition cond;
  Sky sky;
};

struct DayForecast {
  int day;            // 1 = tomorrow
  float tMin, tMax;
  float humidity;
  float pressure;
  float rainProb;     // 0..1
  char letter;
  Condition cond;
  uint8_t confidence; // 0..100
};

struct ForecastResult {
  ShortTerm now;
  DayForecast days[MAX_DAYS];
  int nDays;
  int historyHours;
};

// Returns false if inputs are unusable (no pressure at all).
bool computeForecast(const ForecastInput& in, int days, ForecastResult& out);

int zambrettiIndex(float pSea, Trend trend, int month, bool northern);  // 1..32
char zambrettiLetter(float pSea, Trend trend, int month, bool northern);
const char* zambrettiText(char letter);
const char* conditionName(Condition c);
const char* trendName(Trend t);
const char* skyName(Sky s);

// Sea-level pressure from station pressure and altitude (m).
float seaLevelPressure(float stationHpa, float altitudeM);

}  // namespace wx
