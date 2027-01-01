// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.time.DayOfWeek;
import java.util.Locale;

public class WeatherTest {
    // ---- posts heard on the mesh ----

    private static final String STATION = "34\u00b0F, dry\nWind: N 5 mph, gusts 7\nTemp: low 25, high 34\nSun: 177 W/m2, 15-min avg 170\n"
            + "Light today: 87 J/cm2\nDM me \"Details\" for more";

    private static String temp(String text) {
        WeatherPost p = WeatherPost.parse(text);
        return p == null ? null : p.temperature;
    }

    @Test public void readsAStationsPost() {
        WeatherPost p = WeatherPost.parse(STATION);
        assertEquals("34\u00b0F", p.temperature);
        assertEquals("dry\nWind: N 5 mph, gusts 7\nTemp: low 25, high 34\nSun: 177 W/m2, 15-min avg 170\nLight today: 87 J/cm2", p.rest);
    }

    @Test public void readsOtherWaysToWriteIt() {
        assertEquals("1.5\u00b0C", temp("1.5\u00b0C, rain\nWind: SW 12 km/h, gusts 30"));
        assertEquals("-7\u00b0C", temp("Wind: 3 m/s\nHumidity: 80%\nTemp: \u22127 \u00b0C"));
        assertEquals("1,5\u00b0C", temp("Temperature: 1,5 \u00b0C\nPressure 1013 hPa"));
        assertEquals("72\u00b0F", temp("Temp 72F Hum 40% Wind 5mph"));
        assertEquals("12\u00b0C", temp("London: 12\u00b0C, light rain"));
        assertEquals("12\u00b0C", temp("\u2600 12\u00b0c clear"));
        assertEquals("34\u00b0F", temp("Low 25\u00b0F, high 40\u00b0F\nNow: 34\u00b0F, wind calm"));
        assertEquals("34\u00b0", temp("Now 34\u00b0, dry"));
        assertEquals("50\u00b0F", temp("WX 14:30 50 deg F, wind NW 10 mph"));
        assertEquals("21\u00b0C", temp("Wind 10 km/h, gusts 20, RH 55%, 21C at the ridge"));
    }

    @Test public void partsWithoutTheTemperatureStayReadable() {
        assertEquals("Hum: 40%", WeatherPost.parse("Temp: 72\u00b0F, Hum: 40%").rest);
        assertEquals("dry", WeatherPost.parse("Now: 72\u00b0F, dry").rest);
    }

    @Test public void ordinaryChatIsNotAWeatherPost() {
        for (String s : new String[]{
                "", "\n", "hello", "It's 75F and sunny here, love it", "My CPU runs at 75C with the fan on high",
                "CPU: 50\u00b0C, clear of the throttle", "Node battery 4.1 V, 34C, all clear", "Bake at 200\u00b0C until dry",
                "34\u00b0F, dry?", "Doing 70 mph with the engine at 90C", "Is anyone near 45F? wind is bad", "Meet at 5, wind permitting",
                "Temp: low 25\u00b0F, high 34\u00b0F", "Wind: N 5 mph, gusts 7", "channel 5C is dry", "see https://x.example/34C/dry",
                "999\u00b0C, dry", "1234\u00b0F dry", "v1.5C released, sunny day", "72F"})
            assertNull(s, WeatherPost.parse(s));
    }

    @Test public void whatIsNotTheWeatherNowIsNotShownAsSuch() {
        for (String s : new String[]{"25\u00b0F low, 40\u00b0F high, wind N 5", "Forecast: 45\u00b0F, rain", "Friday: 45\u00b0F, rain", "Sat 45F, sunny",
                "34\u00b0F inside, RH 40%, rain 2", "45C CPU temp, all clear", "25-34\u00b0F, dry", "25\u201334\u00b0F, dry", "Temp-5C, dry"})
            assertNull(s, WeatherPost.parse(s));
        assertEquals("34\u00b0F", temp("Wind: 90\u00b0 10 mph, gusts 15, RH 40%, 34\u00b0F"));   // not the wind's direction
        assertEquals("34\u00b0F", temp("34\u00b0F low 25 high 40"));
        assertEquals("34\u00b0F", temp("34\u00b0F, low 25\u00b0F, high 40\u00b0F"));
        assertEquals("34\u00b0F", temp("34\u00b0F, dry\nBattery 4.1 V"));
    }

    @Test public void readsSymbolsAndShortNames() {
        assertEquals("12.3\u00b0C", temp("\ud83c\udf21 12.3\u00b0C \ud83d\udca7 45% \ud83d\udca8 NW 10 km/h"));
        assertEquals("12.3\u00b0C", temp("T 12.3C H 45%"));
    }

    /** Android's \d takes the digits of every script, desktop Java's only 0 to 9: the pattern may not depend on it. */
    @Test public void digitsOfOtherScriptsAreNotNumbers() {
        assertNull(WeatherPost.parse("\u0663\u0664\u00b0C, dry"));
        assertNull(WeatherPost.parse("\u0663\u0664\u00b0C, wind 5, RH 40%"));
    }

    @Test public void survivesAnyText() {
        java.util.Random r = new java.util.Random(2);
        String[] parts = {"34", "\u00b0", "F", "C", " ", "\n", "wind", "low", ":", "-", ".", ",", "temp", "\ud83c", "a", "%", "hpa", "dry", "?"};
        for (int i = 0; i < 100000; i++) {
            StringBuilder s = new StringBuilder();
            for (int k = r.nextInt(60); k > 0; k--) s.append(parts[r.nextInt(parts.length)]);
            WeatherPost.parse(s.toString());
        }
    }

    // ---- the forecast ----

    private static final long HOUR = 3600000L, T = 1798747200000L;   // Thursday 31 December 2026, 15:00 in New York
    private static final String ANSWER = "{'latitude':40.710335,'longitude':-73.99308,'utc_offset_seconds':-18000,'timezone':'America/New_York',"
            + "'hourly':{'time':[1798747200,1798750800,1798754400,1798758000],'temperature_2m':[45.9,43.7,null,36.6],"
            + "'apparent_temperature':[38.5,37.0,33.0,30.4],'weather_code':[0,61,0,3],'is_day':[1,1,0,0],'wind_speed_10m':[5.7,4.4,4.5,null]},"
            + "'daily':{'time':[1798693200,1798779600,1798866000,1798952400],'weather_code':[3,3,51,0],"
            + "'temperature_2m_max':[46.0,43.4,42.8,null],'temperature_2m_min':[30.4,31.1,33.2,32.3],'precipitation_probability_max':[0,4,88,2]}}";

    private static Forecast forecast(long at) throws JSONException { return new Forecast(new JSONObject(ANSWER.replace('\'', '"')), at); }

    @Test public void takesNowFromTheSavedHours() throws JSONException {
        Forecast f = forecast(T);
        assertEquals(0, f.hourAt(T));
        assertEquals(0, f.hourAt(T + 29 * 60000));
        assertEquals(1, f.hourAt(T + 31 * 60000));
        assertEquals(-1, f.hourAt(T + 2 * HOUR));    // the server did not know
        assertEquals(3, f.hourAt(T + 3 * HOUR));
        assertEquals(-1, f.hourAt(T + 4 * HOUR));
        assertEquals(-1, f.hourAt(T - 2 * HOUR));
        assertEquals(-1, forecast(T - 48 * HOUR).hourAt(T));
        assertEquals(DayOfWeek.THURSDAY, f.date(0).getDayOfWeek());
        assertEquals(0, f.today(T));
        assertEquals(1, f.today(T + 9 * HOUR));      // midnight there
        assertEquals(4, f.today(T + 200 * HOUR));
    }

    @Test public void aBrokenAnswerIsRefused() {
        for (String s : new String[]{"{}", "{'reason':'x','error':true}", ANSWER.replace("'temperature_2m'", "'t'"),
                ANSWER.replace("[1798747200,1798750800,1798754400,1798758000]", "[]"), ANSWER.replace("1798747200", "-5"), ANSWER.replace("'daily'", "'d'")}) {
            try {
                new Forecast(new JSONObject(s.replace('\'', '"')), T);
                fail(s);
            } catch (JSONException expected) { }
        }
    }

    @Test public void asksForRoundedPlacesInAnyLanguage() {
        Locale was = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            WeatherChoice w = choice(false, true);
            w.us = true;
            w.lat = WeatherChoice.round(40.71277);
            w.lon = WeatherChoice.round(-74.00597);
            assertTrue(w.url(), w.url().startsWith("https://api.open-meteo.com/v1/forecast?latitude=40.71&longitude=-74.01&hourly="));
            assertTrue(w.url().contains("&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=auto"));
            assertEquals("40.71,-74.01,us", w.forecast());
            assertEquals(w.toJson(), WeatherChoice.fromJson(w.toJson()).toJson());
        } finally { Locale.setDefault(was); }
        assertNull(WeatherChoice.fromJson(null));
        assertNull(WeatherChoice.fromJson("{"));
        assertNull(WeatherChoice.fromJson("{\"internet\":true}"));   // no place
        assertTrue(WeatherChoice.usualUs(Locale.US));
        assertFalse(WeatherChoice.usualUs(Locale.UK));
        assertFalse(WeatherChoice.usualUs(Locale.forLanguageTag("en-US-u-mu-celsius")));
        assertFalse(WeatherChoice.onEarth(Double.NaN, 0));
    }

    // ---- what the widget shows ----

    private static WeatherChoice choice(boolean heard, boolean internet) {
        WeatherChoice w = new WeatherChoice();
        w.heard = heard;
        w.internet = internet;
        w.place = "Springfield";
        return w;
    }

    private static MeshData heard(String channel, String text, long at) {
        MeshData d = new MeshData();
        add(d, channel, text, at);
        return d;
    }

    private static void add(MeshData d, String channel, String text, long at) {
        MeshData.Post p = new MeshData.Post();
        p.channel = channel;
        p.text = text;
        p.at = p.sent = at;
        d.weather.put(channel, p);
    }

    @Test public void showsAPostWithoutAnyInternet() {
        WeatherLook l = WeatherLook.of(choice(true, false), null, heard("One", STATION, T), T + 5 * HOUR);
        assertEquals("34\u00b0F", l.temp);
        assertEquals("Dry", l.words);
        assertTrue(l.more.startsWith("Wind: N 5 mph, gusts 7\n"));
        assertEquals("One", l.from);
        assertEquals(T, l.at);
        assertTrue(l.heard);
    }

    @Test public void prefersWhatWasJustMeasured() throws JSONException {
        WeatherChoice both = choice(true, true);
        both.us = true;
        assertTrue(WeatherLook.of(both, forecast(T), heard("One", STATION, T - HOUR), T).heard);
        WeatherLook l = WeatherLook.of(both, forecast(T), heard("One", STATION, T - 5 * HOUR), T);
        assertFalse(l.heard);
        assertEquals("46\u00b0F", l.temp);
        assertEquals("Clear", l.words);
        assertEquals("Feels like 39\u00b0F, wind 6 mph", l.more);
        assertEquals("Springfield", l.from);
        assertTrue(WeatherLook.of(both, forecast(T - 72 * HOUR), heard("One", STATION, T - 5 * HOUR), T).heard);
    }

    @Test public void onlyTheChosenChannelCounts() {
        MeshData d = heard("One", STATION, T);
        add(d, "Two", "50\u00b0F, dry", T + 1);
        WeatherChoice w = choice(true, false);
        assertEquals("50\u00b0F", WeatherLook.of(w, null, d, T + 2).temp);
        w.channel = "One";
        assertEquals("34\u00b0F", WeatherLook.of(w, null, d, T + 2).temp);
        w.channel = "Three";
        assertEquals(WeatherLook.Empty.NOTHING_HEARD, WeatherLook.of(w, null, d, T + 2).empty);
    }

    @Test public void saysWhyThereIsNothing() throws JSONException {
        MeshData none = new MeshData();
        assertEquals(WeatherLook.Empty.WAITING, WeatherLook.of(choice(true, true), null, none, T).empty);
        assertEquals(WeatherLook.Empty.OLD_FORECAST, WeatherLook.of(choice(false, true), forecast(T - 49 * HOUR), none, T).empty);
        assertEquals(WeatherLook.Empty.OLD_POST, WeatherLook.of(choice(true, false), null, heard("One", STATION, T - 49 * HOUR), T).empty);
        assertNotNull(Forecast.label(12345));
    }
}
