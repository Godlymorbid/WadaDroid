// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;

/** One saved answer of Open-Meteo. "Now" is read from its hours, so it stays right without internet. */
final class Forecast {
    static final long TOO_OLD = 48 * 3600000L;
    private static final int MAX_HOURS = 72, MAX_DAYS = 7;

    final long at;          // when it was fetched, ms
    final int utcOffset;    // seconds, at the place
    final long[] hour, day; // seconds
    final double[] temp, feels, wind, high, low;   // NaN = not known
    final int[] code, dayCode, dayRain;            // -1 = not known; rain is a chance in %
    final boolean[] light;

    /** Throws if anything needed is missing: then the forecast from before is kept. */
    Forecast(JSONObject o, long at) throws JSONException {
        this.at = at;
        utcOffset = Math.max(-86400, Math.min(86400, o.getInt("utc_offset_seconds")));
        JSONObject h = o.getJSONObject("hourly"), d = o.getJSONObject("daily");
        hour = times(h, MAX_HOURS);
        temp = doubles(h.getJSONArray("temperature_2m"), hour.length);
        feels = doubles(h.optJSONArray("apparent_temperature"), hour.length);
        wind = doubles(h.optJSONArray("wind_speed_10m"), hour.length);
        code = ints(h.optJSONArray("weather_code"), hour.length);
        int[] sun = ints(h.optJSONArray("is_day"), hour.length);
        light = new boolean[hour.length];
        for (int i = 0; i < light.length; i++) light[i] = sun[i] != 0;
        day = times(d, MAX_DAYS);
        high = doubles(d.optJSONArray("temperature_2m_max"), day.length);
        low = doubles(d.optJSONArray("temperature_2m_min"), day.length);
        dayCode = ints(d.optJSONArray("weather_code"), day.length);
        dayRain = ints(d.optJSONArray("precipitation_probability_max"), day.length);
    }

    private static long[] times(JSONObject o, int max) throws JSONException {
        JSONArray a = o.getJSONArray("time");
        long[] t = new long[Math.min(max, a.length())];
        for (int i = 0; i < t.length; i++) {
            t[i] = a.getLong(i);
            if (t[i] < 0 || t[i] > 1L << 33) throw new JSONException("bad time");
        }
        if (t.length == 0) throw new JSONException("no times");
        return t;
    }

    private static double[] doubles(JSONArray a, int n) {
        double[] v = new double[n];
        for (int i = 0; i < n; i++) {
            v[i] = a == null ? Double.NaN : a.optDouble(i);
            if (Math.abs(v[i]) > 999) v[i] = Double.NaN;
        }
        return v;
    }

    private static int[] ints(JSONArray a, int n) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = a == null ? -1 : a.optInt(i, -1);
        return v;
    }

    /** The hour nearest to now (ms), or -1 when this forecast is too old or does not reach it. */
    int hourAt(long now) {
        long i = Math.floorDiv(now / 1000 - hour[0] + 1800, 3600L);   // entry 0 is not always the hour it was asked
        return i >= 0 && i < hour.length && now - at < TOO_OLD && !Double.isNaN(temp[(int) i]) ? (int) i : -1;
    }

    /** The first daily entry that is not over yet; past the end if all are. */
    int today(long now) {
        long today = Math.floorDiv(now / 1000 + utcOffset, 86400L);
        int i = 0;
        while (i < day.length && date(i).toEpochDay() < today) i++;
        return i;
    }

    /** By the answer's own offset: a time zone would be a day off after the clocks go back. */
    LocalDate date(int i) { return LocalDate.ofEpochDay(Math.floorDiv(day[i] + utcOffset, 86400L)); }

    static boolean isSnow(int code) { return code >= 71 && code <= 77 || code == 85 || code == 86; }

    static String label(int code) {
        switch (code) {
            case 0: return "Clear";
            case 1: return "Mostly clear";
            case 2: return "Partly cloudy";
            case 3: return "Cloudy";
            case 45: return "Fog";
            case 48: return "Icy fog";
            case 51: return "Light drizzle";
            case 53: return "Drizzle";
            case 55: return "Heavy drizzle";
            case 56: case 57: return "Icy drizzle";
            case 61: return "Light rain";
            case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: return "Light snow";
            case 73: return "Snow";
            case 75: return "Heavy snow";
            case 77: return "Snow grains";
            case 80: return "Light showers";
            case 81: return "Showers";
            case 82: return "Heavy showers";
            case 85: return "Snow showers";
            case 86: return "Heavy snow showers";
            case 95: return "Thunderstorm";
            case 96: case 97: return "Strong storm";
            case 99: return "Hail storm";
            default: return "";
        }
    }
}
