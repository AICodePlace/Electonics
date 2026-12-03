// Host-side tests for the forecaster:  pio test -e native
#include <math.h>
#include <stdio.h>
#include <unity.h>

#include "../../lib/forecast/forecast.cpp"

using namespace wx;

static const uint32_t NOW = 1764763200;  // 2025-12-03 12:00:00 UTC

// Build `hours` of synthetic history ending at NOW, with a pressure slope
// (hPa/h) over the last day and a 10..20 degC diurnal cycle.
static int build(HourlySample* h, int hours, float p0, float slope) {
  for (int i = 0; i < hours; i++) {
    uint32_t ts = NOW - (uint32_t)(hours - i) * 3600u;
    float hourOfDay = (float)((ts / 3600) % 24);
    h[i].ts = ts;
    h[i].t = 15.0f + 5.0f * sinf((hourOfDay - 9.0f) / 24.0f * 2.0f * (float)M_PI);
    h[i].h = 60.0f;
    int k = i - hours + 1;  // pressure ramps over the last 24 h only
    h[i].p = p0 + slope * (float)(k < -24 ? -24 : k);
    h[i].lux = (hourOfDay > 7 && hourOfDay < 17) ? 20000.0f : 0.0f;
  }
  return hours;
}

static ForecastInput mk(HourlySample* h, int n, float pNow) {
  ForecastInput in;
  in.hist = h;
  in.n = n;
  in.nowTs = NOW;
  in.tzOffsetSec = 0;
  in.tNow = 15;
  in.hNow = 60;
  in.pNow = pNow;
  in.luxNow = 18000;
  in.northern = true;
  return in;
}

void test_zambretti_table() {
  TEST_ASSERT_EQUAL_CHAR('A', zambrettiLetter(1045, TREND_STEADY, 6, true));
  TEST_ASSERT_EQUAL_CHAR('Z', zambrettiLetter(960, TREND_FALLING, 1, true));
  TEST_ASSERT_TRUE(zambrettiIndex(1013, TREND_RISING, 6, true) >= 20);
  TEST_ASSERT_TRUE(zambrettiIndex(1013, TREND_FALLING, 6, true) <= 9);
}

void test_sea_level() {
  TEST_ASSERT_FLOAT_WITHIN(0.5f, 1013.25f, seaLevelPressure(1013.25f, 0));
  TEST_ASSERT_FLOAT_WITHIN(1.0f, 1025.2f, seaLevelPressure(1013.25f, 100));
}

void test_high_rising_is_fair() {
  static HourlySample h[120];
  int n = build(h, 120, 1030, 0.6f);
  ForecastResult r;
  TEST_ASSERT_TRUE(computeForecast(mk(h, n, 1030), 5, r));
  TEST_ASSERT_EQUAL(5, r.nDays);
  TEST_ASSERT_EQUAL(TREND_RISING, r.now.trend);
  TEST_ASSERT_TRUE(r.now.cond <= COND_PARTLY_CLOUDY);
  TEST_ASSERT_TRUE(r.days[0].rainProb < 0.35f);
  // temperatures stay near the observed 10..20 band
  TEST_ASSERT_FLOAT_WITHIN(4.0f, 20.0f, r.days[0].tMax);
  TEST_ASSERT_FLOAT_WITHIN(4.0f, 10.0f, r.days[0].tMin);
  for (int i = 1; i < 5; i++) TEST_ASSERT_TRUE(r.days[i].confidence < r.days[i - 1].confidence);
}

void test_low_falling_is_wet() {
  static HourlySample h[120];
  int n = build(h, 120, 995, -0.6f);
  for (int i = 0; i < n; i++) h[i].h = 90;
  ForecastResult r;
  TEST_ASSERT_TRUE(computeForecast(mk(h, n, 995), 3, r));
  TEST_ASSERT_EQUAL(TREND_FALLING, r.now.trend);
  TEST_ASSERT_TRUE(r.now.cond >= COND_SHOWERS);
  TEST_ASSERT_TRUE(r.days[0].rainProb > 0.6f);
  TEST_ASSERT_TRUE(r.days[0].cond >= COND_SHOWERS);
}

void test_no_history() {
  ForecastResult r;
  ForecastInput in = mk(nullptr, 0, 1012);
  TEST_ASSERT_TRUE(computeForecast(in, 5, r));
  TEST_ASSERT_EQUAL(0, r.historyHours);
  TEST_ASSERT_FLOAT_WITHIN(2.0f, 19.0f, r.days[0].tMax);  // tNow + ~4
  TEST_ASSERT_TRUE(r.days[0].confidence <= 35);
  in.pNow = NAN;
  TEST_ASSERT_FALSE(computeForecast(in, 5, r));
}

// Prints a JSON fixture consumed by server/tests/test_parity.py
void test_dump_fixture() {
  static HourlySample h[120];
  int n = build(h, 120, 1008, -0.12f);
  ForecastResult r;
  computeForecast(mk(h, n, 1008), 5, r);
  printf("PARITY now=%c", r.now.letter);
  for (int i = 0; i < r.nDays; i++)
    printf(" d%d=%c,%.2f,%.2f,%.2f,%.3f,%d", r.days[i].day, r.days[i].letter, r.days[i].tMin,
           r.days[i].tMax, r.days[i].pressure, r.days[i].rainProb, r.days[i].confidence);
  printf("\n");
}

void setUp() {}
void tearDown() {}

int main() {
  UNITY_BEGIN();
  RUN_TEST(test_zambretti_table);
  RUN_TEST(test_sea_level);
  RUN_TEST(test_high_rising_is_fair);
  RUN_TEST(test_low_falling_is_wet);
  RUN_TEST(test_no_history);
  RUN_TEST(test_dump_fixture);
  return UNITY_END();
}
