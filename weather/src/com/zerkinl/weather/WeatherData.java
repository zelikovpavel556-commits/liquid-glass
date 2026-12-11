package com.zerkinl.weather;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

/**
 * Что показать на экране: одна модель на всё приложение.
 *
 * <p>Поля — массивы фиксированной длины, а не списки: рисование идёт в
 * {@code onDraw}, и выделять что-то в кадре незачем.
 */
final class WeatherData {

    static final int HOURS = 8;
    static final int DAYS = 7;

    String city = "";
    float temp, feels, wind, tMax, tMin;
    int humidity, code;
    boolean day = true;
    String sunrise = "", sunset = "";
    long updated;

    int hourCount;
    final String[] hourLabel = new String[HOURS];
    final float[] hourTemp = new float[HOURS];
    final int[] hourCode = new int[HOURS];

    int dayCount;
    final String[] dayLabel = new String[DAYS];
    final int[] dayCode = new int[DAYS];
    final float[] dayMax = new float[DAYS];
    final float[] dayMin = new float[DAYS];

    /**
     * Разбор ответа Open-Meteo. Терпимый: если чего-то нет, поле остаётся
     * пустым, а экран всё равно рисуется.
     */
    static WeatherData parse(String json, String city) throws Exception {
        JSONObject root = new JSONObject(json);
        WeatherData d = new WeatherData();
        d.city = city;
        d.updated = System.currentTimeMillis();

        JSONObject cur = root.optJSONObject("current");
        JSONObject hourly = root.optJSONObject("hourly");
        JSONObject daily = root.optJSONObject("daily");

        // «сейчас» по времени места, а не телефона: город может быть в другом поясе
        String nowIso = cur != null ? cur.optString("time", "") : "";
        if (nowIso.length() >= 13) nowIso = nowIso.substring(0, 13) + ":00";

        JSONArray ht = hourly != null ? hourly.optJSONArray("time") : null;
        JSONArray htemp = hourly != null ? hourly.optJSONArray("temperature_2m") : null;
        JSONArray hcode = hourly != null ? hourly.optJSONArray("weather_code") : null;

        int start = 0;
        if (ht != null && nowIso.length() > 0) {
            for (int i = 0; i < ht.length(); i++) {
                if (ht.optString(i).compareTo(nowIso) >= 0) {
                    start = i;
                    break;
                }
            }
        }
        if (ht != null && htemp != null) {
            int n = Math.min(HOURS, Math.min(ht.length() - start, htemp.length() - start));
            for (int i = 0; i < n; i++) {
                int idx = start + i;
                String t = ht.optString(idx);
                d.hourLabel[i] = t.length() >= 16 ? t.substring(11, 16) : "";
                d.hourTemp[i] = (float) htemp.optDouble(idx, 0);
                d.hourCode[i] = hcode != null ? hcode.optInt(idx, 0) : 0;
            }
            d.hourCount = Math.max(0, n);
        }

        if (cur != null) {
            d.temp = (float) cur.optDouble("temperature_2m", d.hourCount > 0 ? d.hourTemp[0] : 0);
            d.feels = (float) cur.optDouble("apparent_temperature", d.temp);
            d.humidity = cur.optInt("relative_humidity_2m", 0);
            d.wind = (float) cur.optDouble("wind_speed_10m", 0);
            d.code = cur.optInt("weather_code", d.hourCount > 0 ? d.hourCode[0] : 0);
            d.day = cur.optInt("is_day", 1) == 1;
        }

        JSONArray dt = daily != null ? daily.optJSONArray("time") : null;
        JSONArray dcode = daily != null ? daily.optJSONArray("weather_code") : null;
        JSONArray dmax = daily != null ? daily.optJSONArray("temperature_2m_max") : null;
        JSONArray dmin = daily != null ? daily.optJSONArray("temperature_2m_min") : null;
        JSONArray dsr = daily != null ? daily.optJSONArray("sunrise") : null;
        JSONArray dss = daily != null ? daily.optJSONArray("sunset") : null;

        if (dt != null && dmax != null && dmin != null) {
            int n = Math.min(DAYS, Math.min(dt.length(), Math.min(dmax.length(), dmin.length())));
            for (int i = 0; i < n; i++) {
                d.dayLabel[i] = i == 0 ? "Сегодня" : weekday(dt.optString(i));
                d.dayMax[i] = (float) dmax.optDouble(i, 0);
                d.dayMin[i] = (float) dmin.optDouble(i, 0);
                d.dayCode[i] = dcode != null ? dcode.optInt(i, 0) : 0;
            }
            d.dayCount = Math.max(0, n);
            if (n > 0) {
                d.tMax = d.dayMax[0];
                d.tMin = d.dayMin[0];
            }
            d.sunrise = clock(dsr != null && dsr.length() > 0 ? dsr.optString(0) : "");
            d.sunset = clock(dss != null && dss.length() > 0 ? dss.optString(0) : "");
        }
        return d;
    }

    /** "2026-12-11T08:12" -> "08:12" */
    private static String clock(String iso) {
        return iso.length() >= 16 ? iso.substring(11, 16) : "";
    }

    /** "2026-12-12" -> "Сб" */
    private static String weekday(String iso) {
        try {
            String[] p = iso.split("-");
            Calendar c = Calendar.getInstance();
            c.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]));
            String[] n = {"Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"};
            return n[c.get(Calendar.DAY_OF_WEEK) - 1];
        } catch (Throwable t) {
            return iso;
        }
    }

    String tempText() {
        return Math.round(temp) + "°";
    }

    String rangeText() {
        if (dayCount == 0) return "";
        return "макс " + Math.round(tMax) + "° · мин " + Math.round(tMin) + "°";
    }

    String updatedText(long now) {
        if (updated <= 0) return "";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm", Locale.US);
        return f.format(new java.util.Date(updated));
    }
}
