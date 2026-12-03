#include "forecast.h"

#include <math.h>

namespace wx {

// ---- tunables (mirror server/app/forecast.py) ------------------------------
static const float P_CLIM = 1013.25f;       // climatological mean (hPa)
static const float TAU_TREND_H = 18.0f;     // how fast the current tendency fades
static const float TAU_REVERT_H = 72.0f;    // how fast pressure returns to mean
static const float TREND3_THRESHOLD = 1.6f; // hPa / 3 h (Zambretti)
static const float DAY_TREND_THRESHOLD = 2.0f; // hPa / day for projected days
static const float RAIN_CLIM = 0.30f;       // climatological rain probability
static const float DRIFT_DAMP = 0.6f;       // per-day damping of temperature drift

// Zambretti lookup: index (1..32) -> letter.
static const char Z_FALLING[] = "ABDHORUXZ";       // 1..9
static const char Z_STEADY[] = "ABEKNPSWXZ";       // 10..19
static const char Z_RISING[] = "ABCFGIJLMQTYZ";    // 20..32

// Letter -> condition. s=sunny p=partly c=cloudy h=showers r=rain t=storm
static const char LETTER_COND[] = "sspppppccpcccchhchrrrrrrtt";

static const char* const Z_TEXT[26] = {
    "Settled fine",
    "Fine weather",
    "Becoming fine",
    "Fine, becoming less settled",
    "Fine, possible showers",
    "Fairly fine, improving",
    "Fairly fine, possible showers early",
    "Fairly fine, showery later",
    "Showery early, improving",
    "Changeable, mending",
    "Fairly fine, showers likely",
    "Rather unsettled, clearing later",
    "Unsettled, probably improving",
    "Showery, bright intervals",
    "Showery, becoming less settled",
    "Changeable, some rain",
    "Unsettled, short fine intervals",
    "Unsettled, rain later",
    "Unsettled, some rain",
    "Mostly very unsettled",
    "Occasional rain, worse later",
    "Rain at times, very unsettled",
    "Rain at frequent intervals",
    "Rain, very unsettled",
    "Stormy, may improve",
    "Stormy, much rain",
};

static inline float clampf(float v, float lo, float hi) {
  return v < lo ? lo : (v > hi ? hi : v);
}
static inline bool ok(float v) { return !isnan(v); }

// Days since 1970-01-01 -> month (1..12). (Howard Hinnant's civil_from_days)
static int monthFromDays(long z) {
  z += 719468;
  long era = (z >= 0 ? z : z - 146096) / 146097;
  unsigned long doe = (unsigned long)(z - era * 146097);
  unsigned long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  unsigned long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
  unsigned long mp = (5 * doy + 2) / 153;
  return (int)(mp < 10 ? mp + 3 : mp - 9);
}

static long localDay(uint32_t ts, int32_t tz) {
  long long t = (long long)ts + tz;
  return (long)(t >= 0 ? t / 86400 : (t - 86399) / 86400);
}

static float localHourF(uint32_t ts, int32_t tz) {
  long long t = (long long)ts + tz;
  long long s = t % 86400;
  if (s < 0) s += 86400;
  return (float)s / 3600.0f;
}

// Value of field at `hoursAgo` (nearest sample within +-1.5 h), NAN if none.
static float pressureAt(const ForecastInput& in, float hoursAgo) {
  float target = (float)in.nowTs - hoursAgo * 3600.0f;
  float best = NAN, bestD = 1.5f * 3600.0f + 1;
  for (int i = 0; i < in.n; i++) {
    float d = fabsf((float)in.hist[i].ts + 1800.0f - target);  // sample = hour centre
    if (d < bestD && ok(in.hist[i].p)) {
      bestD = d;
      best = in.hist[i].p;
    }
  }
  return best;
}

int zambrettiIndex(float p, Trend trend, int month, bool northern) {
  bool summer = northern ? (month >= 4 && month <= 9) : (month <= 3 || month >= 10);
  float z;
  int lo, hi;
  if (trend == TREND_FALLING) {
    z = 127.0f - 0.12f * p;
    if (!summer) z += 1.0f;  // falling in winter: worse
    lo = 1; hi = 9;
  } else if (trend == TREND_RISING) {
    z = 185.0f - 0.16f * p;
    if (summer) z -= 1.0f;   // rising in summer: better
    lo = 20; hi = 32;
  } else {
    z = 144.0f - 0.13f * p;
    lo = 10; hi = 19;
  }
  int zi = (int)floorf(z + 0.5f);
  if (zi < lo) zi = lo;
  if (zi > hi) zi = hi;
  return zi;
}

char zambrettiLetter(float p, Trend trend, int month, bool northern) {
  int z = zambrettiIndex(p, trend, month, northern);
  if (z <= 9) return Z_FALLING[z - 1];
  if (z <= 19) return Z_STEADY[z - 10];
  return Z_RISING[z - 20];
}

const char* zambrettiText(char letter) {
  if (letter < 'A' || letter > 'Z') return "Unknown";
  return Z_TEXT[letter - 'A'];
}

static Condition letterCondition(char letter) {
  if (letter < 'A' || letter > 'Z') return COND_CLOUDY;
  switch (LETTER_COND[letter - 'A']) {
    case 's': return COND_SUNNY;
    case 'p': return COND_PARTLY_CLOUDY;
    case 'c': return COND_CLOUDY;
    case 'h': return COND_SHOWERS;
    case 'r': return COND_RAIN;
    default: return COND_STORM;
  }
}

const char* conditionName(Condition c) {
  switch (c) {
    case COND_SUNNY: return "sunny";
    case COND_PARTLY_CLOUDY: return "partly_cloudy";
    case COND_CLOUDY: return "cloudy";
    case COND_SHOWERS: return "showers";
    case COND_RAIN: return "rain";
    default: return "storm";
  }
}

const char* trendName(Trend t) {
  return t == TREND_RISING ? "rising" : (t == TREND_FALLING ? "falling" : "steady");
}

const char* skyName(Sky s) {
  switch (s) {
    case SKY_CLEAR: return "clear";
    case SKY_PARTLY: return "partly_cloudy";
    case SKY_OVERCAST: return "overcast";
    case SKY_NIGHT: return "night";
    default: return "unknown";
  }
}

float seaLevelPressure(float stationHpa, float altitudeM) {
  return stationHpa / powf(1.0f - altitudeM / 44330.0f, 5.255f);
}

bool computeForecast(const ForecastInput& in, int days, ForecastResult& out) {
  if (days > MAX_DAYS) days = MAX_DAYS;
  if (days < 1) days = 1;

  // ---- current pressure + tendency ---------------------------------------
  float pNow = in.pNow;
  if (!ok(pNow) && in.n > 0) pNow = in.hist[in.n - 1].p;
  if (!ok(pNow)) return false;

  int histHours = 0;
  float pSum = 0;
  int pCount = 0;
  for (int i = 0; i < in.n; i++) {
    if (ok(in.hist[i].p)) {
      pSum += in.hist[i].p;
      pCount++;
    }
    if (ok(in.hist[i].t) || ok(in.hist[i].p)) histHours++;
  }

  float p3 = pressureAt(in, 3);
  float p24 = pressureAt(in, 24);
  float trend3 = ok(p3) ? pNow - p3 : NAN;
  float trend24 = ok(p24) ? pNow - p24 : NAN;

  float rate;  // hPa per hour
  if (ok(trend3) && ok(trend24)) rate = 0.4f * trend3 / 3.0f + 0.6f * trend24 / 24.0f;
  else if (ok(trend3)) rate = 0.5f * trend3 / 3.0f;
  else if (ok(trend24)) rate = trend24 / 24.0f;
  else rate = 0;

  float pMean = P_CLIM;
  if (histHours >= 48 && pCount > 0) pMean = 0.5f * (pSum / pCount) + 0.5f * P_CLIM;

  int month = monthFromDays(localDay(in.nowTs, in.tzOffsetSec));

  // ---- short term (next ~12 h) -------------------------------------------
  float t3 = ok(trend3) ? trend3 : rate * 3.0f;
  Trend tr = t3 >= TREND3_THRESHOLD ? TREND_RISING
                                    : (t3 <= -TREND3_THRESHOLD ? TREND_FALLING : TREND_STEADY);
  out.now.pressure = pNow;
  out.now.trend3h = trend3;
  out.now.trend = tr;
  out.now.letter = zambrettiLetter(pNow, tr, month, in.northern);
  out.now.cond = letterCondition(out.now.letter);
  out.historyHours = histHours;

  // Sky from the light sensor (only meaningful around midday).
  float hourNow = localHourF(in.nowTs, in.tzOffsetSec);
  out.now.sky = SKY_UNKNOWN;
  if (in.luxNow >= 0) {
    float refMax = 0;
    for (int i = 0; i < in.n; i++) {
      if (in.hist[i].ts + 72u * 3600u >= in.nowTs && in.hist[i].lux > refMax)
        refMax = in.hist[i].lux;
    }
    if (hourNow < 6.0f || hourNow >= 20.0f) {
      out.now.sky = SKY_NIGHT;
    } else if (hourNow >= 10.0f && hourNow < 16.0f && refMax > 1000.0f) {
      float r = in.luxNow / refMax;
      out.now.sky = r > 0.6f ? SKY_CLEAR : (r > 0.25f ? SKY_PARTLY : SKY_OVERCAST);
    }
  }

  // ---- humidity baseline (mean of last 24 h) -----------------------------
  float hSum = 0;
  int hCnt = 0;
  for (int i = 0; i < in.n; i++) {
    if (in.hist[i].ts + 24u * 3600u >= in.nowTs && ok(in.hist[i].h)) {
      hSum += in.hist[i].h;
      hCnt++;
    }
  }
  float hMean = hCnt ? hSum / hCnt : (ok(in.hNow) ? in.hNow : 65.0f);

  // ---- temperature baseline: daily min/max of complete local days ---------
  long today = localDay(in.nowTs, in.tzOffsetSec);
  const int MAXD = 8;
  float dMin[MAXD], dMax[MAXD], dSum[MAXD];
  int dCnt[MAXD];
  int nd = 0;
  for (int k = 0; k < MAXD; k++) {  // slot k = the 8 days before today, oldest first
    dMin[k] = 1e9f;
    dMax[k] = -1e9f;
    dSum[k] = 0;
    dCnt[k] = 0;
  }
  float allMin = 1e9f, allMax = -1e9f, allSum = 0;
  int allCnt = 0;
  for (int i = 0; i < in.n; i++) {
    float t = in.hist[i].t;
    if (!ok(t)) continue;
    if (in.hist[i].ts + 24u * 3600u >= in.nowTs) {
      allMin = t < allMin ? t : allMin;
      allMax = t > allMax ? t : allMax;
      allSum += t;
      allCnt++;
    }
    long di = localDay(in.hist[i].ts, in.tzOffsetSec);
    long k = di - (today - MAXD);
    if (k < 0 || k >= MAXD) continue;
    dMin[k] = t < dMin[k] ? t : dMin[k];
    dMax[k] = t > dMax[k] ? t : dMax[k];
    dSum[k] += t;
    dCnt[k]++;
  }
  // compact list of complete days (>= 18 hourly samples)
  float cMin[MAXD], cMax[MAXD], cMean[MAXD], cX[MAXD];
  for (int k = 0; k < MAXD; k++) {
    if (dCnt[k] >= 18) {
      cMin[nd] = dMin[k];
      cMax[nd] = dMax[k];
      cMean[nd] = dSum[k] / dCnt[k];
      cX[nd] = (float)k;
      nd++;
    }
  }

  float bMin, bMax, slope = 0;
  if (nd >= 1) {
    int use = nd < 3 ? nd : 3;
    float wsum = 0;
    bMin = bMax = 0;
    for (int j = 0; j < use; j++) {
      int idx = nd - use + j;
      float w = (float)(j + 1);
      bMin += w * cMin[idx];
      bMax += w * cMax[idx];
      wsum += w;
    }
    bMin /= wsum;
    bMax /= wsum;
    if (nd >= 2) {
      int use2 = nd < 5 ? nd : 5;
      float mx = 0, my = 0;
      for (int j = nd - use2; j < nd; j++) { mx += cX[j]; my += cMean[j]; }
      mx /= use2;
      my /= use2;
      float sxy = 0, sxx = 0;
      for (int j = nd - use2; j < nd; j++) {
        sxy += (cX[j] - mx) * (cMean[j] - my);
        sxx += (cX[j] - mx) * (cX[j] - mx);
      }
      slope = sxx > 0 ? clampf(sxy / sxx, -3.0f, 3.0f) : 0;
    }
  } else if (allCnt >= 6) {
    bMin = allMin;
    bMax = allMax;
    if (bMax - bMin < 6.0f) {
      float mid = allSum / allCnt;
      bMin = mid - 3.0f;
      bMax = mid + 3.0f;
    }
  } else {
    float t0 = ok(in.tNow) ? in.tNow : 15.0f;
    bMin = t0 - 4.0f;
    bMax = t0 + 4.0f;
  }

  // ---- multi-day projection ----------------------------------------------
  float baseConf = 0.35f + 0.5f * clampf(histHours / 72.0f, 0, 1);
  float hoursToMidnight = 24.0f - hourNow;
  float prevP = pNow;
  float drift = 0;
  for (int d = 1; d <= days; d++) {
    DayForecast& f = out.days[d - 1];
    float h = hoursToMidnight + 12.0f + 24.0f * (d - 1);  // local noon of day d
    float p = pMean + (pNow - pMean) * expf(-h / TAU_REVERT_H) +
              rate * TAU_TREND_H * (1.0f - expf(-h / TAU_TREND_H));
    p = clampf(p, 950.0f, 1050.0f);
    float delta = p - prevP;
    Trend dt = delta >= DAY_TREND_THRESHOLD ? TREND_RISING
                                            : (delta <= -DAY_TREND_THRESHOLD ? TREND_FALLING
                                                                             : TREND_STEADY);
    // month of the forecast day (matters around season boundaries)
    int m = monthFromDays(today + d);
    char letter = zambrettiLetter(p, dt, m, in.northern);

    float rank = (float)(letter - 'A') / 25.0f;
    float rain = 0.05f + 0.9f * rank + (hMean - 65.0f) / 100.0f * 0.4f;
    rain = clampf(rain, 0.02f, 0.98f);
    float conf = baseConf * powf(0.85f, (float)(d - 1));
    rain = RAIN_CLIM + (rain - RAIN_CLIM) * (0.5f + 0.5f * conf);

    Condition c = letterCondition(letter);
    if (rain >= 0.6f && c <= COND_CLOUDY) c = COND_SHOWERS;
    if (rain < 0.2f && (c == COND_SHOWERS || c == COND_RAIN)) c = COND_CLOUDY;
    bool wet = c >= COND_SHOWERS;

    drift += slope * powf(DRIFT_DAMP, (float)d);
    float rangeF = clampf(1.0f + (p - 1013.0f) / 50.0f, 0.6f, 1.3f);
    if (wet) rangeF *= 0.8f;
    float mid = (bMax + bMin) * 0.5f + drift;
    float half = (bMax - bMin) * 0.5f * rangeF;

    f.day = d;
    f.pressure = p;
    f.letter = letter;
    f.cond = c;
    f.rainProb = rain;
    f.tMax = mid + half - (wet ? 1.5f * rain : 0.0f);
    f.tMin = mid - half;
    f.humidity = clampf(hMean + (rain - RAIN_CLIM) * 30.0f, 15.0f, 100.0f);
    f.confidence = (uint8_t)(conf * 100.0f + 0.5f);
    prevP = p;
  }
  out.nDays = days;
  return true;
}

}  // namespace wx
