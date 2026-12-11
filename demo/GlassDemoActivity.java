package com.zerkinl.glass.demo;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.zerkinl.glass.GlassBackdrop;
import com.zerkinl.glass.GlassStats;
import com.zerkinl.glass.GlassView;

import java.util.ArrayList;

/**
 * Живой стенд для движка стекла.
 *
 * <p>Под стеклом — настоящая страница: заголовки, абзацы, «фотографии».
 * Страница листается пальцем, стекло таскается, двумя пальцами меняется его
 * размер, а кнопка ⚙ открывает ползунки: мороз, преломление, кромка,
 * скругление, толщина, хроматика, прозрачность, тень, тонировка, ширина, высота.
 *
 * <p>Страница нарисована в {@link SurfaceView} не для красоты: ровно так же
 * устроен браузер, и ровно поэтому фон приходится снимать через PixelCopy.
 */
public class GlassDemoActivity extends Activity {

    // --- ползунки ---------------------------------------------------------------
    private static final int S_BLUR = 0, S_REFRACT = 1, S_LIP = 2, S_RADIUS = 3,
            S_LENS = 4, S_DEFORM = 5, S_HALO = 6, S_CHROMA = 7, S_CLARITY = 8,
            S_SHADOW = 9, S_TINT = 10, S_WIDTH = 11, S_HEIGHT = 12;
    private static final int N = 13;

    private static final String[] NAMES = {
            "Мороз", "Преломление", "Кромка", "Скругление", "Толщина",
            "Жидкость", "Ореолы", "Хроматика", "Прозрачность", "Тень",
            "Тонировка", "Ширина, %", "Высота, dp"};
    private static final int[] MIN = {0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 30, 24};
    private static final int[] MAX = {40, 30, 24, 60, 60, 80, 300, 40, 100, 100, 140, 100, 180};
    private static final int[] DEF = {10, 8, 9, 27, 30, 35, 80, 12, 34, 40, 40, 100, 54};

    private final SeekBar[] bars = new SeekBar[N];
    private final TextView[] vals = new TextView[N];

    // --- экран ------------------------------------------------------------------
    private float d;
    private int screenW, screenH;

    private SurfaceView page;
    /** та же страница обычным View: снимок для стекла рисуется, а не читается */
    private PageView pageView;
    private boolean viewPage;
    private FrameLayout panel;
    private GlassView glass;
    private TextView label;
    private GlassBackdrop backdrop;
    private View controls;
    private TextView hint;

    private float panelX, panelY;
    private int panelW, panelH;
    /** частота снимка: 0 — каждый кадр */
    private static final int[] CAPS = {60, 30, 15, 0};
    private int capIdx = CAPS.length - 1;   // по умолчанию — каждый кадр
    private boolean needShot = true;

    // --- страница ---------------------------------------------------------------
    private final ArrayList<Block> blocks = new ArrayList<Block>();
    private float contentH;
    private float scroll, drawnScroll = -1f;
    private float vel;
    private boolean draggingPage;

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF();
    private static final Typeface BOLD = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
    private static final Typeface REGULAR = Typeface.DEFAULT;
    /** страница, нарисованная один раз: прокрутка — это блит, а не текст заново */
    private Bitmap pageCache;
    private Canvas pageCacheCanvas;

    private static final int[][] PHOTOS = {
            {0xFF2E5BFF, 0xFF9A5BFF},
            {0xFFFF7A45, 0xFFFFC24B},
            {0xFF14B8A6, 0xFF2563EB},
            {0xFFEF3E7B, 0xFF7C3AED},
    };

    // --- счётчик ----------------------------------------------------------------
    private TextView stats;
    private long lastFrameNs, statsAt;
    private float fps;
    /** снимков в секунду: видно, что даёт кнопка частоты */
    private int lastCaps;
    private float capRate;
    /** сколько стоит отрисовка самой страницы: если растёт — тормозит не стекло */
    private float pageMs;
    /** просадки: кадров дольше 25 мс с прошлого обновления счётчика */
    private int janks;
    /** аппаратный canvas страницы; false — устройство его не дало */
    private boolean hwPage = true;
    private long lastStepNs;

    // --- жесты ------------------------------------------------------------------
    private float grabX, grabY, lastY;
    private boolean onPanel;
    private ScaleGestureDetector scale;
    private VelocityTracker velocity;

    private final Choreographer.FrameCallback loop = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long nanos) {
            step();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        GlassView.enabled = true;
        d = getResources().getDisplayMetrics().density;
        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;

        FrameLayout root = new FrameLayout(this);
        setContentView(root);

        // страница подо всем
        page = new SurfaceView(this);
        // аппаратному canvas нужен именно этот формат, иначе lockHardwareCanvas
        // бросает исключение. Софт-канвас блитит кадр 1080p на CPU (10–15 мс
        // UI-потока), аппаратный — на GPU (десятые доли) — на прокрутке это и
        // было главным лагом стенда
        page.getHolder().setFormat(android.graphics.PixelFormat.RGBA_8888);
        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { rebuild(h.getSurfaceFrame().width()); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { rebuild(w); }
            @Override public void surfaceDestroyed(SurfaceHolder h) { }
        });

        // та же страница, но обычным View: под панелью нет поверхности, и стекло
        // снимает её отрисовкой в маленький битмап — так работает универсальный путь
        pageView = new PageView(this);
        pageView.setBackgroundColor(0xFFF7F8FA);
        pageView.setVisibility(View.GONE);
        root.addView(pageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // стекло
        panel = new FrameLayout(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(Math.round(54 * d), Math.round(54 * d));
        root.addView(panel, plp);

        glass = new GlassView(this);
        glass.setInset(Math.round(12 * d));
        panel.addView(glass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        label = new TextView(this);
        label.setText("Жидкое стекло");
        label.setTextSize(16);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(0xFF121316);
        label.setGravity(Gravity.CENTER);
        label.setPadding(Math.round(16 * d), 0, Math.round(16 * d), 0);
        panel.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        backdrop = new GlassBackdrop(panel, glass);
        backdrop.pad(Math.round(12 * d)).fallback(0xFFF7F8FA);

        // подсказка и кнопка настроек
        hint = new TextView(this);
        hint.setText("Тяните стекло · двумя пальцами — размер");
        hint.setTextSize(12);
        hint.setTextColor(0xFF6B7078);
        hint.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
        hint.setBackground(round(0xD9FFFFFF, 12));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP | Gravity.START;
        hlp.leftMargin = Math.round(14 * d);
        hlp.topMargin = Math.round(12 * d);
        root.addView(hint, hlp);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { hint.animate().alpha(0f).setDuration(400).withEndAction(
                    new Runnable() { @Override public void run() { hint.setVisibility(View.GONE); } }); }
        }, 6000);

        // цифры, а не ощущения: время кадра стекла, задержка снимка и частота страницы
        stats = new TextView(this);
        stats.setTextSize(11);
        stats.setTextColor(0xFF3A3D42);
        stats.setTypeface(Typeface.MONOSPACE);
        stats.setPadding(Math.round(10 * d), Math.round(5 * d), Math.round(10 * d), Math.round(5 * d));
        stats.setBackground(round(0xD9FFFFFF, 10));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.gravity = Gravity.TOP | Gravity.START;
        slp.leftMargin = Math.round(14 * d);
        slp.topMargin = Math.round(46 * d);
        root.addView(stats, slp);

        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(20);
        gear.setTextColor(0xFFEDEFF3);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(round(0xF01B1C1F, 22));
        gear.setClickable(true);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(Math.round(44 * d), Math.round(44 * d));
        glp.gravity = Gravity.TOP | Gravity.END;
        glp.rightMargin = Math.round(14 * d);
        glp.topMargin = Math.round(10 * d);
        root.addView(gear, glp);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleControls(); }
        });

        controls = buildControls();
        controls.setVisibility(View.GONE);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screenH * 0.62f));
        clp.gravity = Gravity.TOP;
        clp.topMargin = Math.round(64 * d);
        clp.leftMargin = Math.round(12 * d);
        clp.rightMargin = Math.round(12 * d);
        root.addView(controls, clp);

        // позиция и размер по умолчанию
        panelW = Math.round(maxPanelW() * DEF[S_WIDTH] / 100f);
        panelH = Math.round(DEF[S_HEIGHT] * d);
        panelX = Math.round(16 * d);
        panelY = Math.round(screenH * 0.42f);
        applyAll();

        scale = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector det) {
                if (!onPanel) return false;
                float f = det.getScaleFactor();
                setBar(S_WIDTH, Math.round(value(S_WIDTH) * f));
                setBar(S_HEIGHT, Math.round(value(S_HEIGHT) * f));
                return true;
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        Choreographer.getInstance().postFrameCallback(loop);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Choreographer.getInstance().removeFrameCallback(loop);
    }

    // --- кадр -------------------------------------------------------------------

    private void step() {
        long now = System.nanoTime();
        if (lastFrameNs != 0) {
            float dt = (now - lastFrameNs) / 1e9f;
            if (dt > 0.0005f) fps = fps * 0.9f + (1f / dt) * 0.1f;
            // 25 мс — это уже 40 кадров в секунду: пропущенный кадр видно глазом
            if (dt > 0.025f) janks++;
        }
        lastFrameNs = now;
        if (stats != null && now - statsAt > 250000000L) {
            float dt = (now - statsAt) / 1e9f;
            int caps = GlassStats.captures;
            if (dt > 0.05f) capRate = (caps - lastCaps) / dt;
            lastCaps = caps;
            int jankRate = dt > 0.05f ? Math.round(janks / dt) : 0;
            janks = 0;
            statsAt = now;
            stats.setText(String.format(java.util.Locale.US,
                    "стекло %.1f+%.1f мс · снимок %.0f мс · сн %.0f/с\n"
                            + "страница %.1f мс · %d просадок/с · %.0f к/с",
                    GlassStats.frameMs, GlassStats.uploadMs, GlassStats.captureMs,
                    capRate, pageMs, jankRate, fps));
        }

        if (Math.abs(vel) > 30f) {
            scroll += vel / 60f;
            vel *= 0.94f;
            draggingPage = true;
        } else if (Math.abs(vel) > 0f) {
            vel = 0f;
        }
        clampScroll();
        if (scroll != drawnScroll) {
            if (viewPage) pageView.invalidate();
            else drawPage();
            drawnScroll = scroll;
            needShot = true;
        }
        if (needShot) {
            needShot = false;
            // частоту снимка выбирает сам GlassBackdrop: он видит, сколько стоит
            // чтение, и сам берёт реже, когда оно дорогое. Ручное «через кадр»
            // здесь только мешало — движок и страница боролись за один кадр
            backdrop.refresh();
        }
    }

    /** Страница, нарисованная обычным View: её и снимает универсальный путь. */
    private final class PageView extends View {
        PageView(android.content.Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            final long t0 = System.nanoTime();
            c.drawColor(0xFFF7F8FA);
            c.save();
            c.translate(0, -scroll);
            drawBlocks(c, getWidth());
            c.restore();
            // это время записи в display list, а не работы GPU: у обычного View
            // на UI-потоке остаётся именно оно. Снимок для стекла рисует этот же
            // onDraw в софт-канвас — его время уже считается как «снимок»
            if (c.isHardwareAccelerated()) pageMs = (System.nanoTime() - t0) / 1000000f;
        }
    }

    // --- касания ----------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(e);
        scale.onTouchEvent(e);

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                onPanel = insidePanel(e.getX(), e.getY());
                grabX = e.getX() - panelX;
                grabY = e.getY() - panelY;
                lastY = e.getY();
                vel = 0f;
                draggingPage = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (onPanel && e.getPointerCount() == 1) {
                    float nx = e.getX() - grabX;
                    float ny = e.getY() - grabY;
                    // стекло жидкое: тело отстаёт от пальца и пружинит обратно
                    glass.kick(nx - panelX, ny - panelY);
                    panelX = nx;
                    panelY = ny;
                    layoutPanel();
                    needShot = true;
                } else if (!onPanel && e.getPointerCount() == 1) {
                    float dy = lastY - e.getY();
                    if (Math.abs(dy) > 0f) {
                        scroll += dy;
                        lastY = e.getY();
                        clampScroll();
                        draggingPage = true;
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!onPanel) {
                    // бросок страницы: скорость пальца с затуханием в step()
                    velocity.computeCurrentVelocity(1000);
                    vel = -velocity.getYVelocity();
                    if (Math.abs(vel) > 6000f) vel = vel > 0 ? 6000f : -6000f;
                    if (Math.abs(vel) < 120f) vel = 0f;
                }
                velocity.recycle();
                velocity = null;
                return true;
        }
        return true;
    }

    private boolean insidePanel(float x, float y) {
        return x >= panelX && x <= panelX + panelW && y >= panelY && y <= panelY + panelH;
    }

    // --- размеры панели ---------------------------------------------------------

    private float maxPanelW() {
        return screenW - 32 * d;
    }

    private void applyAll() {
        glass.setBlur(value(S_BLUR) * d);
        glass.setRefract(value(S_REFRACT) * d);
        float lip = value(S_LIP) * d;
        glass.setLip(lip);
        glass.setBevel(lip + 9 * d);
        glass.setRadius(value(S_RADIUS) * d);
        glass.setLens(value(S_LENS) / 1000f);
        glass.setLiquid(value(S_DEFORM) / 1000f);
        glass.setHalo(value(S_HALO) / 100f);
        glass.setChroma(value(S_CHROMA) / 1000f);
        glass.setClarity(value(S_CLARITY) / 100f);
        glass.setShadow(value(S_SHADOW) / 100f);
        glass.setTint(Color.argb(value(S_TINT), 24, 26, 30));

        int w = Math.round(maxPanelW() * value(S_WIDTH) / 100f);
        int h = Math.round(value(S_HEIGHT) * d);
        if (w != panelW || h != panelH) {
            panelW = w;
            panelH = h;
            layoutPanel();
            needShot = true;
        }
        glass.refresh();
    }

    /**
     * Переключение источника картинки под стеклом: поверхность (как видео в ленте,
     * снимок через PixelCopy) или обычный View (снимок отрисовкой). Второй путь и
     * есть универсальность: он работает над чем угодно.
     */
    private void setPageMode(boolean views) {
        viewPage = views;
        if (views && blocks.isEmpty()) rebuild(screenW);
        page.setVisibility(views ? View.GONE : View.VISIBLE);
        pageView.setVisibility(views ? View.VISIBLE : View.GONE);
        // явно сказали, что снимать; null — снова искать поверхность самому
        backdrop.content(views ? pageView : null);
        if (views) pageView.invalidate();
        drawnScroll = -1f;
        needShot = true;
        glass.refresh();
    }

    private void layoutPanel() {
        if (panelW > screenW) panelW = screenW;
        if (panelH > screenH) panelH = screenH;
        if (panelX < 0) panelX = 0;
        if (panelY < 0) panelY = 0;
        if (panelX + panelW > screenW) panelX = screenW - panelW;
        if (panelY + panelH > screenH) panelY = screenH - panelH;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (lp.width != panelW || lp.height != panelH) {
            lp.width = panelW;
            lp.height = panelH;
            panel.setLayoutParams(lp);
        }
        // перенос трансляцией: перекладывать всю иерархию на каждое движение пальца
        // — это measure/layout, а не движение
        panel.setX(panelX);
        panel.setY(panelY);
    }

    private int value(int i) {
        return MIN[i] + bars[i].getProgress();
    }

    private void setBar(int i, int v) {
        if (bars[i] == null) return;
        if (v < MIN[i]) v = MIN[i];
        if (v > MAX[i]) v = MAX[i];
        bars[i].setProgress(v - MIN[i]);
    }

    // --- настройки на экране ----------------------------------------------------

    private View buildControls() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(round(0xF51B1C1F, 20));
        col.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(14 * d), Math.round(10 * d));
        col.setClickable(true);   // чтобы тап по настройкам не листал страницу
        col.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) { return true; }
        });

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Настройки стекла");
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF1F3F6);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(0xFF9AA0A8);
        close.setPadding(Math.round(10 * d), 0, Math.round(6 * d), 0);
        close.setClickable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleControls(); }
        });
        head.addView(close);
        col.addView(head);

        ScrollView sc = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sc.addView(list);
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scp.topMargin = Math.round(4 * d);
        col.addView(sc, scp);

        for (int i = 0; i < N; i++) addSlider(list, i);

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Строка", "Панель", "Карточка"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView b = button(names[i]);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { preset(idx); }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = Math.round(8 * d);
            presets.addView(b, blp);
        }
        TextView off = button(GlassView.enabled ? "Выключить" : "Включить");
        off.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GlassView.applyTo(panel, !GlassView.enabled);
                panel.setBackground(GlassView.enabled ? null : round(0xF0222428, 18));
                label.setTextColor(GlassView.enabled ? 0xFF121316 : 0xFFF1F3F6);
                ((TextView) v).setText(GlassView.enabled ? "Выключить" : "Включить");
                needShot = true;
            }
        });
        presets.addView(off, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Math.round(10 * d);
        col.addView(presets, plp);

        // как часто снимать страницу: главный рычаг, его и надо щупать
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        final TextView fps = button("Снимок: сам");
        fps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                capIdx = (capIdx + 1) % CAPS.length;
                backdrop.captureFps(CAPS[capIdx]);
                ((TextView) v).setText(CAPS[capIdx] == 0
                        ? "Снимок: сам" : "Снимок " + CAPS[capIdx] + "/с");
                needShot = true;
            }
        });
        tools.addView(fps, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView mode = button("Страница: поверхность");
        mode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setPageMode(!viewPage);
                ((TextView) v).setText(viewPage ? "Страница: View" : "Страница: поверхность");
            }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = Math.round(8 * d);
        tools.addView(mode, mlp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Math.round(8 * d);
        col.addView(tools, tlp);

        return col;
    }

    private void addSlider(LinearLayout parent, final int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Math.round(6 * d);
        parent.addView(row, rlp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView name = new TextView(this);
        name.setText(NAMES[idx]);
        name.setTextSize(12);
        name.setTextColor(0xFFC7CBD2);
        TextView val = new TextView(this);
        val.setTextSize(12);
        val.setTextColor(0xFF8E949D);
        val.setGravity(Gravity.END);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(val);
        row.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(MAX[idx] - MIN[idx]);
        bar.setPadding(0, 0, 0, 0);
        bars[idx] = bar;
        vals[idx] = val;
        bar.setProgress(DEF[idx] - MIN[idx]);
        val.setText(String.valueOf(DEF[idx]));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean user) {
                vals[idx].setText(String.valueOf(MIN[idx] + p));
                if (bars[S_BLUR] != null) applyAll();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        row.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(30 * d)));
    }

    private TextView button(String text) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(0xFFEDEFF3);
        b.setGravity(Gravity.CENTER);
        b.setPadding(0, Math.round(8 * d), 0, Math.round(8 * d));
        b.setBackground(round(0xFF303237, 14));
        b.setClickable(true);
        return b;
    }

    private void preset(int idx) {
        final int[][] sets = {
                {10, 8, 9, 27, 30, 35, 90, 12, 34, 40, 40, 100, 54},   // строка адреса
                {11, 11, 9, 32, 25, 30, 80, 12, 32, 40, 40, 92, 64},    // панель кнопок
                {11, 10, 9, 28, 20, 25, 70, 10, 28, 50, 40, 86, 112},   // карточка меню
        };
        int[] v = sets[idx];
        for (int i = 0; i < N; i++) setBar(i, v[i]);
        applyAll();
    }

    private void toggleControls() {
        if (controls.getVisibility() == View.VISIBLE) {
            controls.setVisibility(View.GONE);
        } else {
            controls.setVisibility(View.VISIBLE);
            controls.bringToFront();
        }
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusDp * d);
        return g;
    }

    // --- страница ---------------------------------------------------------------

    private static final int H1 = 0, H2 = 1, P = 2, PHOTO = 3, CAPTION = 4;

    private static final class Block {
        int kind;
        String text;
        String[] lines;
        float y, h;
        int photo;
        Shader shader;
    }

    private void rebuild(int w) {
        if (w <= 0) return;
        blocks.clear();
        add(H1, "Жидкое стекло", 0);
        add(CAPTION, "Движок из браузера Аура · OpenGL ES 2.0", 0);
        add(PHOTO, null, 0);
        add(P, "Панель не рисует размытие по картинке, которую видит окно: страница либо живёт в отдельной поверхности и снимается через PixelCopy, либо рисуется обычным View, и тогда её область просто перерисовывается в маленький битмап. Второй путь дешевле и работает над чем угодно — переключите его кнопкой в настройках.", 0);
        add(H2, "Откуда берётся объём", 0);
        add(P, "У самой кромки страница остаётся резкой и вытягивается наружу по нормали. Это преломление, и именно оно превращает размытый прямоугольник в плитку стекла. Сдвиньте панель на текст: буквы у края изогнутся.", 0);
        add(PHOTO, null, 1);
        add(P, "Ширина кромки, сила преломления, скругление, мороз, толщина, хроматика и тонировка — всё крутится здесь же, в ⚙. Ничего не нужно пересобирать: шейдер перерисовывается на лету.", 0);
        add(H2, "Живой фон", 0);
        add(PHOTO, null, 2);
        add(P, "Прокрутите страницу под панелью: мороз следует за содержимым, а не застывает картинкой. В браузере так же — обновление идёт кадр за кадром, пока страница едет.", 0);
        add(PHOTO, null, 3);
        add(H2, "Попробуйте", 0);
        add(P, "Потяните стекло за любое место — оно поедет. Двумя пальцами — размер. Кнопки внизу настроек ставят готовые наборы: строка адреса, панель кнопок, карточка меню.", 0);
        add(CAPTION, "MIT · github.com/zelikovpavel556-commits/liquid-glass", 0);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float pad = 22 * d;
        float maxW = w - pad * 2;
        float y = 28 * d;
        for (Block b : blocks) {
            switch (b.kind) {
                case H1:
                    p.setTextSize(30 * d);
                    p.setTypeface(BOLD);
                    b.lines = wrap(b.text, p, maxW);
                    b.h = b.lines.length * 38 * d;
                    break;
                case H2:
                    p.setTextSize(21 * d);
                    p.setTypeface(BOLD);
                    b.lines = wrap(b.text, p, maxW);
                    b.h = b.lines.length * 28 * d;
                    break;
                case P:
                    p.setTextSize(15 * d);
                    p.setTypeface(Typeface.DEFAULT);
                    b.lines = wrap(b.text, p, maxW);
                    b.h = b.lines.length * 22 * d;
                    break;
                case PHOTO:
                    b.h = 190 * d;
                    break;
                case CAPTION:
                    p.setTextSize(12 * d);
                    p.setTypeface(Typeface.DEFAULT);
                    b.lines = wrap(b.text, p, maxW);
                    b.h = b.lines.length * 17 * d;
                    break;
            }
            b.y = y;
            if (b.kind == PHOTO) {
                int[] c = PHOTOS[b.photo % PHOTOS.length];
                b.shader = new LinearGradient(pad, b.y, w - pad, b.y + b.h,
                        c[0], c[1], Shader.TileMode.CLAMP);
            }
            y += b.h + (b.kind == H1 ? 10 * d : b.kind == H2 ? 8 * d : 14 * d);
        }
        contentH = y + 40 * d;
        drawnScroll = -1f;
        clampScroll();
        if (pageView != null) pageView.invalidate();
        // кэш страницы соберётся сам, если аппаратный canvas окажется недоступен
        if (pageCache != null) {
            pageCache.recycle();
            pageCache = null;
            pageCacheCanvas = null;
        }
    }

    private void add(int kind, String text, int photo) {
        Block b = new Block();
        b.kind = kind;
        b.text = text;
        b.photo = photo;
        blocks.add(b);
    }

    private static String[] wrap(String text, Paint p, float maxW) {
        ArrayList<String> out = new ArrayList<String>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String cand = line.length() == 0 ? word : line + " " + word;
            if (line.length() == 0 || p.measureText(cand) <= maxW) {
                line.setLength(0);
                line.append(cand);
            } else {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out.toArray(new String[0]);
    }

    private void clampScroll() {
        int vh = viewPage ? pageView.getHeight() : page.getHeight();
        if (vh <= 0) vh = screenH;
        float max = Math.max(0, contentH - vh);
        if (scroll < 0) scroll = 0;
        if (scroll > max) scroll = max;
    }

    private void drawPage() {
        SurfaceHolder h = page.getHolder();
        if (h.getSurface() == null || !h.getSurface().isValid()) return;
        final long t0 = System.nanoTime();
        Canvas c = null;
        boolean hw = false;
        try {
            if (hwPage) {
                try {
                    c = h.lockHardwareCanvas();
                    hw = c != null;
                } catch (Throwable t) {
                    // телефон не дал аппаратный canvas: дальше софт, как раньше
                    hwPage = false;
                }
            }
            if (c == null) {
                // софт-канвас: текст заново каждый кадр слишком дорог, поэтому одна
                // картинка на всю страницу и блит. Аппаратному canvas битмап не
                // нужен и вреден: страница выше предела текстуры, её пришлось бы
                // резать на куски и заливать в видеопамять заново
                if (pageCache == null) renderPageCache(page.getWidth());
                c = h.lockCanvas();
                if (c == null) return;
            }
            c.drawColor(0xFFF7F8FA);
            if (hw || pageCache == null) {
                c.save();
                c.translate(0, -scroll);
                drawBlocks(c, c.getWidth());
                c.restore();
            } else {
                c.drawBitmap(pageCache, 0, -scroll, null);
            }
        } finally {
            if (c != null) h.unlockCanvasAndPost(c);
        }
        pageMs = (System.nanoTime() - t0) / 1000000f;
    }

    private void drawBlocks(Canvas c, int w) {
        float pad = 22 * d;
        for (Block b : blocks) {
            switch (b.kind) {
                case H1:
                    textPaint.setTextSize(30 * d);
                    textPaint.setTypeface(BOLD);
                    textPaint.setColor(0xFF121316);
                    drawLines(c, b, pad, 0);
                    break;
                case H2:
                    textPaint.setTextSize(21 * d);
                    textPaint.setTypeface(BOLD);
                    textPaint.setColor(0xFF121316);
                    drawLines(c, b, pad, 0);
                    break;
                case P:
                    textPaint.setTextSize(15 * d);
                    textPaint.setTypeface(REGULAR);
                    textPaint.setColor(0xFF3A3D42);
                    drawLines(c, b, pad, 0);
                    break;
                case CAPTION:
                    textPaint.setTextSize(12 * d);
                    textPaint.setTypeface(REGULAR);
                    textPaint.setColor(0xFF8A8F98);
                    drawLines(c, b, pad, 0);
                    break;
                case PHOTO:
                    drawPhoto(c, b, pad, w);
                    break;
            }
        }
    }

    /** вся страница одним битмапом, чтобы прокрутка была блитом, а не текстом */
    private void renderPageCache(int w) {
        if (w <= 0 || contentH <= 0) return;
        int h = Math.max(1, Math.round(contentH));
        if (pageCache != null && pageCache.getWidth() == w && pageCache.getHeight() == h) {
            pageCacheCanvas.drawColor(0xFFF7F8FA);
            drawBlocks(pageCacheCanvas, w);
            return;
        }
        Bitmap b;
        try {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            if (pageCache != null) pageCache.recycle();
            pageCache = null;
            pageCacheCanvas = null;
            return;
        }
        if (pageCache != null) pageCache.recycle();
        pageCache = b;
        pageCacheCanvas = new Canvas(b);
        pageCacheCanvas.drawColor(0xFFF7F8FA);
        drawBlocks(pageCacheCanvas, w);
    }

    private void drawLines(Canvas c, Block b, float x, float extra) {
        float y = b.y + extra;
        if (b.lines == null) return;
        float step = b.kind == H1 ? 38 * d : b.kind == H2 ? 28 * d : b.kind == P ? 22 * d : 17 * d;
        for (String s : b.lines) {
            y += step;
            c.drawText(s, x, y - step * 0.25f, textPaint);
        }
    }

    private void drawPhoto(Canvas c, Block b, float pad, int w) {
        tmp.set(pad, b.y, w - pad, b.y + b.h);
        photoPaint.setShader(b.shader);
        c.drawRoundRect(tmp, 18 * d, 18 * d, photoPaint);
        photoPaint.setShader(null);

        // «фотография»: пара светлых пятен и затемнение под подпись
        circlePaint.setColor(0x33FFFFFF);
        float cx = tmp.left + tmp.width() * 0.28f;
        float cy = tmp.top + tmp.height() * 0.34f;
        c.drawCircle(cx, cy, tmp.height() * 0.20f, circlePaint);
        c.drawCircle(tmp.left + tmp.width() * 0.72f, tmp.top + tmp.height() * 0.26f,
                tmp.height() * 0.11f, circlePaint);
        circlePaint.setColor(0x26000000);
        c.drawCircle(tmp.left + tmp.width() * 0.62f, tmp.top + tmp.height() * 0.86f,
                tmp.height() * 0.34f, circlePaint);

        textPaint.setTextSize(12 * d);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(0xE6FFFFFF);
        String cap = b.photo == 0 ? "мороз и преломление на кромке"
                : b.photo == 1 ? "буквы у края изгибаются"
                : b.photo == 2 ? "фон едет — стекло следует"
                : "готовые наборы в ⚙";
        c.drawText(cap, tmp.left + 14 * d, tmp.bottom - 14 * d, textPaint);
    }
}
