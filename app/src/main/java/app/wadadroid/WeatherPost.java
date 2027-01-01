// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the weather in a channel message. Every weather station writes its own format, so this looks
 * for a temperature with its unit and then for signs of a report: measured values, or a line that
 * starts with the temperature and names the weather. People also write temperatures in ordinary chat.
 * What is not understood is shown as it was written.
 */
final class WeatherPost {
    // [0-9]: on Android \d is a digit of any script, which parseDouble refuses. Not straight after a
    // dash, which may be a range ("25-34") or a minus.
    private static final Pattern TEMP = Pattern.compile("(?<![\\w.,\u2212\u2013-])([-\u2212]?[0-9]{1,3}(?:[.,][0-9]{1,2})?)[ \\u00a0\\u202f]?"
            + "(?:(?:\u00b0|\u00ba|deg(?:rees?)?)\\s?([CFcf])?|([CF]))(?![\\p{L}\\d])");
    /** Before a temperature: it is not the one outside now. */
    private static final Pattern NOT_NOW = Pattern.compile("(?i)\\b(low|high|min|max|lo|hi|feels?( like)?|dew ?(point|pt)|(wind ?)?chill|heat index"
            + "|water|soil|inside|indoors?|forecast|later|overnight|tonight|tomorrow|yesterday|record|average|avg"
            + "|(?:mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:day)?)\\W*$");
    /** Right behind it: "25 F low". But in "34 F low 25" the word belongs to the next number. */
    private static final Pattern NOT_NOW_EITHER = Pattern.compile("(?i)^ ?\\(?(?:low|high|min|max|lo|hi|feels?( like)?|dew ?(?:point|pt)"
            + "|(?:wind ?)?chill|heat index|water|soil|inside|indoors?|tonight|tomorrow|yesterday)\\b(?![ :]*[-\u2212]?\\d)");
    /** "Wind: 90\u00b0" is where it comes from. */
    private static final Pattern DIRECTION = Pattern.compile("(?i)\\b(?:wind|gusts?|dir|direction|from|bearing|heading)\\b[^\\d\\n]*$");
    /** All that may stand before the temperature on its line when little else says "report". */
    private static final Pattern LEAD = Pattern.compile("(?i)(?:[^\\p{L}\\d]"
            + "|\\b(?:now|currently|current|temp|temperature|t|air|outside|outdoors?|weather|wx|\\d{1,2}:\\d{2}(?: ?[ap]m)?)\\b"
            + "|^\\p{L}[\\p{L}\\d .'-]{0,30}:)*");
    private static final Pattern MACHINE = Pattern.compile("(?i)\\b(cpu|gpu|soc|chip|battery|batt|board|radio|node|engine|oven|nozzle|bed"
            + "|printer|solder\\w*|pool|fridge|freezer|coolant|water)\\b");
    private static final Pattern MEASURED = Pattern.compile("(?i)"
            + "\\b(?:wind|gusts?|gusting)\\b[^\\d\\n]{0,16}\\d"
            + "|\\bh\\b\\W{0,3}\\d{1,3} ?%|\ud83d\udca7\\W{0,3}\\d|\ud83d\udca8[^\\d\\n]{0,8}\\d"
            + "|\\b(?:humidity|hum|rh)\\b\\W{0,3}\\d{1,3}|\\b\\d{1,3} ?% ?(?:humidity|hum|rh)\\b"
            + "|\\b\\d{2,4}(?:[.,]\\d{1,2})? ?(?:hpa|mbar|mb|inhg)\\b"
            + "|\\b(?:low|high|min|max|lo|hi)\\b\\W{0,3}\\d"
            + "|\\b(?:rain|precip\\w*|snow)\\b\\W{0,3}\\d"
            + "|\\b(?:dew ?(?:point|pt)|feels like|uv(?: index)?)\\b\\W{0,3}\\d"
            + "|\\b\\d+(?:[.,]\\d+)? ?w/m");
    private static final Pattern WEATHER = Pattern.compile("(?i)\\b(wind|windy|breezy|calm|humid|rain\\w*|drizzle|showers?|snow\\w*|sleet|hail"
            + "|fog|foggy|mist|haze|hazy|storms?|thunder\\w*|sun|sunny|clouds?|cloudy|overcast|clear|fair|dry|wet)\\b");
    private static final Pattern INVITE = Pattern.compile("(?im)^\\W*(?:dm|pm|reply|send|text me|message me)\\b.*$");

    final String temperature;   // as written, with the degree sign
    final String rest;          // the other words, one thought per line

    private WeatherPost(String temperature, String rest) { this.temperature = temperature; this.rest = rest; }

    /** Null if this is not a weather report. */
    static WeatherPost parse(String text) {
        Matcher m = TEMP.matcher(text);
        while (m.find()) {
            String before = text.substring(text.lastIndexOf('\n', m.start()) + 1, m.start());
            if (NOT_NOW.matcher(before).find() || MACHINE.matcher(before).find() || NOT_NOW_EITHER.matcher(text.substring(m.end())).find()) continue;
            char unit = m.group(2) != null ? m.group(2).charAt(0) : m.group(3) != null ? m.group(3).charAt(0) : ' ';
            if (unit == ' ' && DIRECTION.matcher(before).find()) continue;
            String number = m.group(1).replace('\u2212', '-');
            double t = Double.parseDouble(number.replace(',', '.'));
            if (t < -90 || t > (unit == 'C' || unit == 'c' ? 60 : 140)) continue;
            String others = text.substring(0, m.start()) + "\n" + text.substring(m.end());
            int measured = count(MEASURED.matcher(others));
            boolean report = measured >= 2 || LEAD.matcher(before).matches() && text.indexOf('?') < 0
                    && (measured == 1 || WEATHER.matcher(others).find() && !MACHINE.matcher(text.substring(m.end()).split("[,;\n]", 2)[0]).find());
            if (!report) continue;
            String shown = number + "\u00b0" + (unit == ' ' ? "" : String.valueOf(Character.toUpperCase(unit)));
            return new WeatherPost(shown, tidy(text.substring(0, m.start()), text.substring(m.end())));
        }
        return null;
    }

    private static int count(Matcher m) {
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    /** What is left once the temperature is shown on its own: "Temp: , Wind: 5" becomes "Wind: 5". */
    private static String tidy(String before, String after) {
        before = before.replaceAll("(?i)(\\b(temp(erature)?|t|now|currently|outside|air)\\b)?[ :=]*$", "");
        after = after.replaceAll("^[-\\s,;|/.\u2022]+", "");
        String s = before + (before.isEmpty() || before.endsWith("\n") ? "" : " ") + after;
        return INVITE.matcher(s).replaceAll("").replaceAll("\\s*\\n\\s*", "\n").trim();
    }
}
