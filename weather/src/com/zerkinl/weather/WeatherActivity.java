package com.zerkinl.weather;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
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
import java.util.ArrayList;
import java.util.List;

/**
 * Погода на жидком стекле.
 *
 * <p>Экран — небо и три стеклянные плиты над ним: пилюля с городом, карта
 * текущей погоды и шторка с прогнозом. Все три снимают одно и то же небо, но
 * каждая своим {@link GlassBackdrop}: кромка у каждой проходит по облакам и по
 * силуэту города, и преломление видно именно там.
 *
 * <p>Данные — Open-Meteo, без ключа. Последний ответ по каждому городу
 * сохраняется, поэтому переключение между городами и запуск без сети
 * показывают погоду сразу.
 */
public class WeatherActivity extends Activity {

    private static final String PREFS = "weather";
    private static final int REQ_LOC = 7;
    private static final int MAX_CITIES = 8;

    private static final int FAINT = 0x8AA4BAD4;
    /** Дымчатая тонировка стекла: белый текст должен читаться и на дневном небе. */
    private static final int TINT = Color.argb(58, 10, 22, 44);
    private static final int TINT_LIGHT = Color.argb(42, 10, 22, 44);

    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private boolean fitted;
    private SkyView sky;
    private TopBar topBar;
    private CurrentCard card;
    private SheetView sheet;

    private FrameLayout barPanel, cardPanel, sheetPanel, cityPanel;
    private GlassView barGlass, cardGlass, sheetGlass, cityGlass;
    private GlassBackdrop barShot, cardShot, sheetShot, cityShot;

    private View scrim;
    private EditText searchField;
    private CityListView cityList;

    private final List<Cities.City> cities = new ArrayList<>();
    private final List<Cities.City> found = new ArrayList<>();
    private int idx;
    private WeatherData data;

    private float d;
    private int screenH;
    private int statusBar;
    private boolean running;
    private long lastSky, lastShot;
    private boolean modal;
    private int fetchSeq;
    private int searchSeq;
    private Runnable searchTask;

    // --- анимация ---------------------------------------------------------------

    private final Choreographer.FrameCallback loop = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long nanos) {
            long now = System.nanoTime();
            if (now - lastSky > 55_000_000L) {
                float dt = Math.min(0.2f, (now - lastSky) / 1e9f);
                lastSky = now;
                sky.advance(dt);
            }
            if (now - lastShot > 170_000_000L) {
                lastShot = now;
                refreshAll();
            }
            if (running) Choreographer.getInstance().postFrameCallback(this);
        }
    };

    // --- жизнь ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        GlassView.enabled = true;
        d = getResources().getDisplayMetrics().density;
        screenH = getResources().getDisplayMetrics().heightPixels;

        // небо уходит под строку состояния: над пилюлей не должно быть полосы
        int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        statusBar = sbId > 0 ? getResources().getDimensionPixelSize(sbId) : Math.round(24 * d);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(0xFF0E2340);

        root = new FrameLayout(this);
        setContentView(root);

        // небо — первым: его снимают все стеклянные плиты
        sky = new SkyView(this);
        root.addView(sky, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildBar(root);
        buildCard(root);
        buildSheet(root);
        buildCityPanel(root);

        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                int rh = b - t;
                if (rh <= 0) return;
                fit(rh);
                // клавиатура поднимает низ окна: шторка городов не должна уезжать
                // за верхний край, поэтому её высота ограничена содержимым
                int h = Math.round(Math.min(screenH * 0.64f, rh - 16 * d));
                ViewGroup.LayoutParams lp = cityPanel.getLayoutParams();
                if (lp.height != h && h > 0) {
                    lp.height = h;
                    cityPanel.setLayoutParams(lp);
                }
            }
        });

        loadCities();
        select(prefs().getInt("idx", 0), true);
        panelPost();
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

    @Override
    public void onBackPressed() {
        if (modal) {
            closeCities();
            return;
        }
        super.onBackPressed();
    }

    // --- разметка ---------------------------------------------------------------

    /** Пилюля с городом и обновлением. */
    private void buildBar(FrameLayout root) {
        barPanel = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(54 * d));
        lp.gravity = Gravity.TOP;
        lp.topMargin = statusBar + Math.round(10 * d);
        lp.leftMargin = lp.rightMargin = Math.round(12 * d);
        root.addView(barPanel, lp);

        barGlass = glass(26, 12, 9, 0.9f, 0.013f, TINT_LIGHT);
        barPanel.addView(barGlass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        topBar = new TopBar(this);
        topBar.setListener(new TopBar.Listener() {
            @Override public void onCity() { openCities(); }
            @Override public void onRefresh() { refreshNow(); }
            @Override public void onPrev() { if (idx > 0) select(idx - 1, false); }
            @Override public void onNext() {
                if (idx < cities.size() - 1) select(idx + 1, false);
            }
        });
        barPanel.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Большая карта: температура и мелочи. */
    private void buildCard(FrameLayout root) {
        cardPanel = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(212 * d));
        lp.gravity = Gravity.TOP;
        lp.topMargin = statusBar + Math.round(82 * d);
        lp.leftMargin = lp.rightMargin = Math.round(16 * d);
        root.addView(cardPanel, lp);

        cardGlass = glass(32, 18, 13, 0.85f, 0.016f, TINT);
        cardPanel.addView(cardGlass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card = new CurrentCard(this);
        cardPanel.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Шторка с прогнозом: её можно потянуть вниз, чтобы обновить. */
    private void buildSheet(FrameLayout root) {
        sheetPanel = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.50f));
        lp.gravity = Gravity.BOTTOM;
        lp.bottomMargin = Math.round(8 * d);
        lp.leftMargin = lp.rightMargin = Math.round(10 * d);
        root.addView(sheetPanel, lp);

        sheetGlass = glass(30, 20, 13, 0.8f, 0.014f, TINT);
        sheetPanel.addView(sheetGlass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sheet = new SheetView(this);
        sheetPanel.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sheetPanel.setClickable(true);
        sheetPanel.setOnTouchListener(new android.view.View.OnTouchListener() {
            private float start;
            private boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging = true;
                        start = e.getRawY();
                        sheetPanel.animate().cancel();
                        sheetGlass.kick(0, 30 * d);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (!dragging) return true;
                        float dy = e.getRawY() - start;
                        if (dy < 0) dy *= 0.18f;   // вверх шторка почти не тянется
                        dy = Math.max(-40 * d, Math.min(180 * d, dy));
                        float step = dy - sheetPanel.getTranslationY();
                        sheetPanel.setTranslationY(dy);
                        if (step != 0f) sheetGlass.kick(0, step * 1.4f);
                        refreshAll();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (!dragging) return true;
                        dragging = false;
                        final float pulled = sheetPanel.getTranslationY();
                        boolean ask = e.getActionMasked() == MotionEvent.ACTION_UP
                                && pulled > 70 * d;
                        sheetPanel.animate().translationY(0)
                                .setDuration(460)
                                .setInterpolator(new OvershootInterpolator(0.55f))
                                .start();
                        sheetGlass.kick(0, -pulled * 1.2f);
                        if (ask) refreshNow();
                        return true;
                    }
                    default:
                        return true;
                }
            }
        });
    }

    /** Шторка городов: поиск, сохранённые точки и «моё местоположение». */
    private void buildCityPanel(FrameLayout root) {
        scrim = new View(this);
        scrim.setBackgroundColor(0x33000000);
        scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeCities(); }
        });
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        cityPanel = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.64f));
        lp.gravity = Gravity.BOTTOM;
        lp.bottomMargin = Math.round(8 * d);
        lp.leftMargin = lp.rightMargin = Math.round(10 * d);
        root.addView(cityPanel, lp);
        cityPanel.setVisibility(View.GONE);

        cityGlass = glass(30, 20, 13, 0.8f, 0.014f, TINT);
        cityPanel.addView(cityGlass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Math.round(22 * d), Math.round(18 * d),
                Math.round(22 * d), Math.round(12 * d));
        cityPanel.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("ГОРОДА");
        title.setTextSize(11);
        title.setLetterSpacing(0.14f);
        title.setTextColor(FAINT);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(19);
        close.setTextColor(0xB8C6DA);
        close.setPadding(Math.round(12 * d), 0, Math.round(4 * d), 0);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeCities(); }
        });
        head.addView(close);
        col.addView(head);

        searchField = new EditText(this);
        searchField.setHint("Поиск города");
        searchField.setHintTextColor(0x80FFFFFF);
        searchField.setTextColor(0xFFF4F7FF);
        searchField.setTextSize(16);
        searchField.setSingleLine(true);
        searchField.setBackground(null);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setPadding(0, Math.round(12 * d), 0, Math.round(10 * d));
        searchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { askSearch(s.toString()); }
        });
        col.addView(searchField);

        View line = new View(this);
        line.setBackgroundColor(0x1FFFFFFF);
        col.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(1 * d)));

        cityList = new CityListView(this);
        cityList.setListener(new CityListView.Listener() {
            @Override public void onMe() { closeCities(); useMe(); }
            @Override public void onSaved(int i) { closeCities(); select(i, false); }
            @Override public void onRemove(int i) { removeCity(i); }
            @Override public void onFound(int i) {
                if (i < 0 || i >= found.size()) return;
                addCity(found.get(i));
            }
        });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        llp.topMargin = Math.round(6 * d);
        col.addView(cityList, llp);
    }

    /**
     * Первый раз после разметки: шторка и карта считаются от настоящей высоты
     * окна, а не от размера экрана. Иначе на телефоне с жестовой навигацией они
     * съезжают друг на друга.
     */
    private void fit(int rh) {
        if (fitted) return;
        fitted = true;

        ViewGroup.LayoutParams lp = sheetPanel.getLayoutParams();
        lp.height = Math.round(Math.max(260 * d, rh * 0.50f));
        sheetPanel.setLayoutParams(lp);

        lp = cardPanel.getLayoutParams();
        lp.height = Math.round(Math.max(192 * d, Math.min(212 * d, rh * 0.30f)));
        cardPanel.setLayoutParams(lp);
    }

    /** Одна и та же рука: разные радиусы и мороз, один характер. */
    private GlassView glass(float radiusDp, float blurDp, float refractDp,
                            float halo, float chroma, int tint) {
        GlassView g = new GlassView(this);
        g.setRadius(radiusDp * d);
        g.setBlur(blurDp * d);
        g.setLip(11 * d);
        g.setBevel(24 * d);
        g.setRefract(refractDp * d);
        g.setLens(0.020f);
        g.setLiquid(0.032f);
        g.setHalo(halo);
        g.setChroma(chroma);
        g.setClarity(0.30f);
        g.setShadow(0.48f);
        g.setTint(tint);
        return g;
    }

    /** Снимки создаются, когда разметка уже есть: иначе нечего считать. */
    private void panelPost() {
        sky.post(new Runnable() {
            @Override public void run() {
                if (barShot == null) {
                    barShot = new GlassBackdrop(barPanel, barGlass)
                            .pad(Math.round(10 * d)).fallback(skyColor())
                            .content(sky);
                    cardShot = new GlassBackdrop(cardPanel, cardGlass)
                            .pad(Math.round(14 * d)).fallback(skyColor())
                            .content(sky);
                    sheetShot = new GlassBackdrop(sheetPanel, sheetGlass)
                            .pad(Math.round(14 * d)).fallback(skyColor())
                            .content(sky);
                    cityShot = new GlassBackdrop(cityPanel, cityGlass)
                            .pad(Math.round(14 * d)).fallback(skyColor())
                            .content(sky);
                }
                refreshAll();
            }
        });
    }

    private void refreshAll() {
        if (barShot != null) barShot.refresh();
        if (cardShot != null) cardShot.refresh();
        if (sheetShot != null) sheetShot.refresh();
        if (cityShot != null && modal) cityShot.refresh();
    }

    // --- данные -----------------------------------------------------------------

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private void loadCities() {
        cities.clear();
        String raw = prefs().getString("cities", null);
        if (raw != null) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Cities.City c = new Cities.City(
                            o.optString("n", "Город"),
                            o.optString("c", ""),
                            o.optDouble("la", 0),
                            o.optDouble("lo", 0));
                    c.me = o.optBoolean("me", false);
                    cities.add(c);
                }
            } catch (Throwable ignored) {
                // испорченный список — не повод открыться пустым
            }
        }
        if (cities.isEmpty()) {
            for (Cities.City c : Cities.defaults()) cities.add(c);
            saveCities();
        }
    }

    private void saveCities() {
        JSONArray arr = new JSONArray();
        for (Cities.City c : cities) {
            JSONObject o = new JSONObject();
            try {
                o.put("n", c.name);
                o.put("c", c.country);
                o.put("la", c.lat);
                o.put("lo", c.lon);
                o.put("me", c.me);
            } catch (Throwable ignored) {
                continue;
            }
            arr.put(o);
        }
        prefs().edit().putString("cities", arr.toString()).apply();
    }

    /** Выбрать город: сначала кэш (мгновенно), потом сеть. */
    private void select(int i, boolean quiet) {
        if (cities.isEmpty()) loadCities();
        idx = Math.max(0, Math.min(cities.size() - 1, i));
        prefs().edit().putInt("idx", idx).apply();

        final Cities.City c = cities.get(idx);
        topBar.setCity(c.name, c.me);
        topBar.setPages(cities.size(), idx);

        String cached = prefs().getString(Cities.key(c), null);
        boolean shown = false;
        if (cached != null) {
            try {
                apply(WeatherData.parse(cached, c.name), false);
                shown = true;
            } catch (Throwable ignored) {
                // кэш битый — просто пойдём в сеть
            }
        }
        if (!shown) {
            data = null;
            card.setData(null);
            sheet.setData(null);
            topBar.setStatus("обновление…");
        }
        fetch(c);
    }

    private void refreshNow() {
        if (cities.isEmpty()) return;
        Cities.City c = cities.get(idx);
        if (c.me) {
            useMe();
            return;
        }
        fetch(c);
    }

    private void fetch(final Cities.City c) {
        if (c.me && Math.abs(c.lat) < 0.001 && Math.abs(c.lon) < 0.001) {
            useMe();
            return;
        }
        final int seq = ++fetchSeq;
        topBar.setStatus("обновление…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String json = http("https://api.open-meteo.com/v1/forecast"
                            + "?latitude=" + c.lat + "&longitude=" + c.lon
                            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,"
                            + "is_day,weather_code,wind_speed_10m"
                            + "&hourly=temperature_2m,weather_code"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                            + "sunrise,sunset"
                            + "&timezone=auto&forecast_days=7&wind_speed_unit=ms");
                    final WeatherData w = WeatherData.parse(json, c.name);
                    prefs().edit().putString(Cities.key(c), json).apply();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (seq != fetchSeq) return;
                            apply(w, true);
                        }
                    });
                } catch (final Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (seq != fetchSeq) return;
                            failed();
                        }
                    });
                }
            }
        }, "weather-fetch").start();
    }

    private void failed() {
        if (data == null) {
            topBar.setStatus("нет сети");
            toast("Не удалось получить погоду");
        } else {
            topBar.setStatus("нет сети · данные от " + data.updatedText(System.currentTimeMillis()));
        }
    }

    private void apply(WeatherData w, boolean kick) {
        data = w;
        card.setData(w);
        sheet.setData(w);
        sky.setDay(w.day);
        sky.setKind(w.kind);

        final int fallback = skyColor();
        if (barShot != null) {
            barShot.fallback(fallback);
            cardShot.fallback(fallback);
            sheetShot.fallback(fallback);
            cityShot.fallback(fallback);
        }
        topBar.setStatus("обновлено " + w.updatedText(System.currentTimeMillis()));
        refreshAll();
        if (kick && sheetGlass != null) sheetGlass.kick(0, 22 * d);
    }

    private int skyColor() {
        return data != null && !data.day ? 0xFF1B2A48 : 0xFF63A0D8;
    }

    // --- города -----------------------------------------------------------------

    private void addCity(Cities.City c) {
        for (int i = 0; i < cities.size(); i++) {
            if (cities.get(i).same(c)) {
                closeCities();
                select(i, false);
                return;
            }
        }
        if (cities.size() >= MAX_CITIES) {
            toast("Больше " + MAX_CITIES + " городов не помещается");
            return;
        }
        cities.add(c);
        saveCities();
        closeCities();
        select(cities.size() - 1, false);
    }

    private void removeCity(int i) {
        if (i < 0 || i >= cities.size() || cities.size() <= 1) {
            toast("Хотя бы один город должен остаться");
            return;
        }
        cities.remove(i);
        saveCities();
        if (idx >= cities.size()) idx = cities.size() - 1;
        else if (i < idx) idx--;
        select(idx, false);
        refreshCityList();
    }

    private void refreshCityList() {
        if (cityList != null) cityList.setData(cities, idx, found);
    }

    private void openCities() {
        modal = true;
        refreshCityList();
        cityPanel.setVisibility(View.VISIBLE);
        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(180).start();

        final float off = cityPanel.getHeight() > 0 ? cityPanel.getHeight() : screenH * 0.7f;
        cityPanel.setTranslationY(off);
        cityPanel.animate().translationY(0)
                .setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .start();

        searchField.setText("");
        found.clear();
        refreshCityList();
        searchField.post(new Runnable() {
            @Override public void run() {
                searchField.requestFocus();
                InputMethodManager im = (InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
                if (cityShot != null) cityShot.refresh();
            }
        });
    }

    private void closeCities() {
        if (!modal) return;
        modal = false;
        hideKeyboard();
        scrim.animate().alpha(0f).setDuration(180).start();
        cityPanel.animate().translationY(cityPanel.getHeight() + 60 * d)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator(1.2f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (modal) return;
                        cityPanel.setVisibility(View.GONE);
                        scrim.setVisibility(View.GONE);
                    }
                }).start();
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null && searchField != null) {
            im.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        }
        if (searchField != null) searchField.clearFocus();
    }

    private void askSearch(final String q) {
        if (searchTask != null) ui.removeCallbacks(searchTask);
        final String query = q.trim();
        if (query.length() < 2) {
            searchSeq++;
            found.clear();
            refreshCityList();
            return;
        }
        searchTask = new Runnable() {
            @Override public void run() { doSearch(query); }
        };
        ui.postDelayed(searchTask, 380);
    }

    private void doSearch(final String query) {
        final int seq = ++searchSeq;
        new Thread(new Runnable() {
            @Override public void run() {
                final List<Cities.City> out = new ArrayList<>();
                try {
                    String json = http("https://geocoding-api.open-meteo.com/v1/search"
                            + "?name=" + URLEncoder.encode(query, "UTF-8")
                            + "&count=5&language=ru&format=json");
                    JSONArray r = new JSONObject(json).optJSONArray("results");
                    if (r != null) {
                        for (int i = 0; i < r.length(); i++) {
                            JSONObject o = r.getJSONObject(i);
                            out.add(new Cities.City(
                                    o.optString("name", query),
                                    o.optString("country", ""),
                                    o.getDouble("latitude"),
                                    o.getDouble("longitude")));
                        }
                    }
                } catch (Throwable ignored) {
                    // пустой ответ — тоже ответ
                }
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (seq != searchSeq || !modal) return;
                        found.clear();
                        found.addAll(out);
                        refreshCityList();
                    }
                });
            }
        }, "weather-search").start();
    }

    // --- местоположение ---------------------------------------------------------

    private void useMe() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOC);
            return;
        }
        startLocate();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] res) {
        super.onRequestPermissionsResult(req, p, res);
        if (req != REQ_LOC) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            startLocate();
        } else {
            toast("Без доступа к геопозиции не найти, где вы");
            topBar.setStatus("");
        }
    }

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) { onFix(l); }
        @Override public void onStatusChanged(String provider, int status, Bundle extra) { }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
    };

    private final Runnable locateTimeout = new Runnable() {
        @Override public void run() {
            stopLocate();
            topBar.setStatus("не смогли определить место");
            toast("Не удалось определить местоположение");
        }
    };

    private LocationManager lm() {
        return (LocationManager) getSystemService(Context.LOCATION_SERVICE);
    }

    private void startLocate() {
        topBar.setStatus("ищем вас…");
        final LocationManager lm = lm();
        if (lm == null) return;

        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Throwable ignored) {
                // провайдер может быть выключен или запрещён
            }
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < 1000L * 60 * 20) {
            onFix(best);
            return;
        }

        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0,
                        locListener, Looper.getMainLooper());
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0, 0,
                        locListener, Looper.getMainLooper());
            }
            ui.postDelayed(locateTimeout, 15000);
        } catch (SecurityException e) {
            toast("Нет доступа к геопозиции");
            topBar.setStatus("");
        }
    }

    private void stopLocate() {
        ui.removeCallbacks(locateTimeout);
        try {
            LocationManager lm = lm();
            if (lm != null) lm.removeUpdates(locListener);
        } catch (Throwable ignored) {
            // уже сняли
        }
    }

    private void onFix(Location l) {
        stopLocate();

        Cities.City me = null;
        for (Cities.City c : cities) {
            if (c.me) {
                me = c;
                break;
            }
        }
        if (me == null) {
            me = new Cities.City("Моё местоположение", l.getLatitude(), l.getLongitude());
            me.me = true;
            cities.add(me);
        } else {
            me.lat = l.getLatitude();
            me.lon = l.getLongitude();
        }
        saveCities();
        final int i = cities.indexOf(me);
        closeCities();
        select(i, false);
    }

    // --- сеть -------------------------------------------------------------------

    private static String http(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "LiquidWeather/1.1 (Android)");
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

    /** Запасной фон, если стекло не рисуется: без него панель была бы прозрачной. */
    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusDp * d);
        return g;
    }
}
