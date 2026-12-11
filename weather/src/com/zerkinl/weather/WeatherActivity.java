package com.zerkinl.weather;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.zerkinl.glass.GlassBackdrop;
import com.zerkinl.glass.GlassView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * Погода: небо под стеклом и одна стеклянная шторка поверх.
 *
 * <p>Стекло здесь работает универсальным путём: под шторкой нет ни видео, ни
 * поверхности — только градиент и облака, поэтому {@code GlassBackdrop} рисует
 * область панели в маленький битмап. Облака ползут медленно, и раз в ~140 мс
 * снимок берётся заново: под морозом видно, что небо живое.
 *
 * <p>Данные — Open-Meteo, без ключа и без регистрации. Последний ответ
 * сохраняется, поэтому приложение открывается сразу и переживает отсутствие
 * сети.
 */
public class WeatherActivity extends Activity {

    private static final String PREFS = "weather";
    private static final double DEFAULT_LAT = 55.7558;
    private static final double DEFAULT_LON = 37.6173;
    private static final String DEFAULT_CITY = "Москва";

    private final Handler ui = new Handler(Looper.getMainLooper());

    private SkyView sky;
    private HeaderView header;
    private SheetView sheet;
    private FrameLayout panel;
    private GlassView glass;
    private GlassBackdrop backdrop;

    private WeatherData data;
    private float d;
    private int screenH;

    private boolean running;
    private long lastSky, lastShot;
    /** откуда потянули шторку и насколько */
    private float dragStart;
    private boolean dragging;

    private final Choreographer.FrameCallback loop = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long nanos) {
            long now = System.nanoTime();
            if (now - lastSky > 55_000_000L) {
                float dt = Math.min(0.2f, (now - lastSky) / 1e9f);
                lastSky = now;
                sky.advance(dt);
            }
            if (now - lastShot > 140_000_000L) {
                lastShot = now;
                if (backdrop != null) backdrop.refresh();
            }
            if (running) Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        GlassView.enabled = true;
        d = getResources().getDisplayMetrics().density;
        screenH = getResources().getDisplayMetrics().heightPixels;

        getWindow().setStatusBarColor(0xFF1B3F73);
        getWindow().setNavigationBarColor(0xFF1A2742);

        FrameLayout root = new FrameLayout(this);
        setContentView(root);

        // небо — первым: его и снимает стекло
        sky = new SkyView(this);
        root.addView(sky, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        header = new HeaderView(this);
        header.setListener(new HeaderView.Listener() {
            @Override public void onCity() { askCity(); }
            @Override public void onRefresh() { refreshNow(); }
        });
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.44f));
        root.addView(header, hp);

        // шторка: то самое стекло
        panel = new FrameLayout(this);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.58f));
        pp.gravity = Gravity.BOTTOM;
        root.addView(panel, pp);

        if (!GlassView.supported(this)) {
            panel.setBackground(round(0xE0202C42, 30));
        }

        glass = new GlassView(this);
        glass.setRadius(30 * d);
        glass.setBlur(16 * d);
        glass.setLip(12 * d);
        glass.setBevel(26 * d);
        glass.setRefract(11 * d);
        glass.setLens(0.012f);
        glass.setLiquid(0.03f);
        glass.setHalo(0.85f);
        glass.setChroma(0.014f);
        glass.setClarity(0.30f);
        glass.setShadow(0.45f);
        glass.setTint(Color.argb(22, 255, 255, 255));
        glass.setInset(14 * d);
        panel.addView(glass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sheet = new SheetView(this);
        sheet.setInset(14 * d);
        panel.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // потянуть шторку вниз — обновить погоду. Стекло при этом сжимается:
        // тело у него не жёсткое
        panel.setClickable(true);
        panel.setOnTouchListener(new android.view.View.OnTouchListener() {
            @Override public boolean onTouch(android.view.View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging = true;
                        dragStart = e.getRawY();
                        panel.animate().cancel();
                        glass.kick(0, 36 * d);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging) return true;
                        float dy = e.getRawY() - dragStart;
                        // вверх почти не тянется: шторка стоит на нижней кромке
                        if (dy < 0) dy *= 0.18f;
                        dy = Math.max(-40 * d, Math.min(180 * d, dy));
                        float step = dy - panel.getTranslationY();
                        panel.setTranslationY(dy);
                        if (step != 0f) glass.kick(0, step * 1.4f);
                        if (backdrop != null) backdrop.refresh();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                    default:
                        if (!dragging) return true;
                        dragging = false;
                        final float pulled = panel.getTranslationY();
                        boolean ask = e.getActionMasked() == MotionEvent.ACTION_UP
                                && pulled > 70 * d;
                        panel.animate().translationY(0)
                                .setDuration(460)
                                .setInterpolator(new OvershootInterpolator(0.55f))
                                .start();
                        glass.kick(0, -pulled * 1.2f);
                        if (ask) refreshNow();
                        return true;
                }
            }
        });

        backdrop = new GlassBackdrop(panel, glass);
        backdrop.pad(Math.round(16 * d)).fallback(0xFF3E7DC0).content(sky);

        // сначала то, что уже было, потом свежее: экран не пустой ни секунды
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String cached = sp.getString("json", null);
        String city = sp.getString("city", DEFAULT_CITY);
        float lat = sp.getFloat("lat", (float) DEFAULT_LAT);
        float lon = sp.getFloat("lon", (float) DEFAULT_LON);
        if (cached != null) {
            try {
                apply(WeatherData.parse(cached, city));
            } catch (Throwable ignored) {
                // испорченный кэш — не повод не показать погоду
            }
        }
        fetch(lat, lon, city);
        panel.post(new Runnable() {
            @Override public void run() { backdrop.refresh(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        running = true;
        lastSky = lastShot = System.nanoTime();
        Choreographer.getInstance().postFrameCallback(loop);
    }

    @Override
    protected void onPause() {
        super.onPause();
        running = false;
        Choreographer.getInstance().removeFrameCallback(loop);
    }

    // --- данные -------------------------------------------------------------------

    private void apply(WeatherData w) {
        data = w;
        header.setData(w);
        sheet.setData(w);
        sky.setDay(w.day);
        if (backdrop != null) backdrop.fallback(w.day ? 0xFF3E7DC0 : 0xFF1A2742);
        getWindow().setStatusBarColor(w.day ? 0xFF1B3F73 : 0xFF070C1A);
        header.setStatus("обновлено " + w.updatedText(System.currentTimeMillis()));
        if (backdrop != null) backdrop.refresh();
        if (glass != null) glass.kick(0, 24 * d);
    }

    private void refreshNow() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        fetch(sp.getFloat("lat", (float) DEFAULT_LAT),
                sp.getFloat("lon", (float) DEFAULT_LON),
                sp.getString("city", DEFAULT_CITY));
    }

    private void fetch(final double lat, final double lon, final String city) {
        header.setStatus("обновление…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String json = http("https://api.open-meteo.com/v1/forecast"
                            + "?latitude=" + lat + "&longitude=" + lon
                            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,"
                            + "is_day,weather_code,wind_speed_10m"
                            + "&hourly=temperature_2m,weather_code"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                            + "sunrise,sunset"
                            + "&timezone=auto&forecast_days=7&wind_speed_unit=ms");
                    final WeatherData w = WeatherData.parse(json, city);
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString("json", json)
                            .putString("city", city)
                            .putFloat("lat", (float) lat)
                            .putFloat("lon", (float) lon)
                            .apply();
                    ui.post(new Runnable() {
                        @Override public void run() { apply(w); }
                    });
                } catch (final Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() { failed(t); }
                    });
                }
            }
        }, "weather-fetch").start();
    }

    private void failed(Throwable t) {
        if (data == null) {
            header.setStatus("нет сети");
            toast("Не удалось получить погоду");
        } else {
            header.setStatus("нет сети · данные от " + data.updatedText(System.currentTimeMillis()));
        }
    }

    /** Поиск города по названию: у Open-Meteo есть геокодер без ключа. */
    private void askCity() {
        final EditText e = new EditText(this);
        e.setHint("Москва");
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this)
                .setTitle("Город")
                .setView(e)
                .setPositiveButton("Найти", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int which) {
                        findCity(e.getText().toString().trim());
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void findCity(final String name) {
        if (name.length() == 0) return;
        header.setStatus("ищем город…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String q = URLEncoder.encode(name, "UTF-8");
                    String json = http("https://geocoding-api.open-meteo.com/v1/search"
                            + "?name=" + q + "&count=1&language=ru&format=json");
                    JSONObject o = new JSONObject(json);
                    JSONArray r = o.optJSONArray("results");
                    if (r == null || r.length() == 0) {
                        ui.post(new Runnable() {
                            @Override public void run() {
                                header.setStatus("");
                                toast("Город не найден");
                            }
                        });
                        return;
                    }
                    JSONObject c = r.getJSONObject(0);
                    final double lat = c.getDouble("latitude");
                    final double lon = c.getDouble("longitude");
                    String n = c.optString("name", name);
                    String country = c.optString("country", "");
                    final String label = country.length() == 0 ? n : n + ", " + country;
                    ui.post(new Runnable() {
                        @Override public void run() { fetch(lat, lon, label); }
                    });
                } catch (Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            header.setStatus("");
                            toast("Не удалось найти город");
                        }
                    });
                }
            }
        }, "weather-geo").start();
    }

    private static String http(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "LiquidWeather/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new java.io.IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusDp * d);
        return g;
    }
}
