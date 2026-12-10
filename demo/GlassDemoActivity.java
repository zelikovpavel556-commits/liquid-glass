package com.zerkinl.glass.demo;

import android.app.Activity;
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
            S_LENS = 4, S_CHROMA = 5, S_CLARITY = 6, S_SHADOW = 7, S_TINT = 8,
            S_WIDTH = 9, S_HEIGHT = 10;
    private static final int N = 11;

    private static final String[] NAMES = {
            "Мороз", "Преломление", "Кромка", "Скругление", "Толщина",
            "Хроматика", "Прозрачность", "Тень", "Тонировка",
            "Ширина, %", "Высота, dp"};
    private static final int[] MIN = {0, 0, 1, 0, 0, 0, 0, 0, 0, 30, 24};
    private static final int[] MAX = {40, 30, 24, 60, 60, 40, 100, 100, 140, 100, 180};
    private static final int[] DEF = {10, 8, 9, 27, 30, 12, 34, 40, 40, 100, 54};

    private final SeekBar[] bars = new SeekBar[N];
    private final TextView[] vals = new TextView[N];

    // --- экран ------------------------------------------------------------------
    private float d;
    private int screenW, screenH;

    private SurfaceView page;
    private FrameLayout panel;
    private GlassView glass;
    private TextView label;
    private GlassBackdrop backdrop;
    private View controls;
    private TextView hint;

    private float panelX, panelY;
    private int panelW, panelH;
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

    private static final int[][] PHOTOS = {
            {0xFF2E5BFF, 0xFF9A5BFF},
            {0xFFFF7A45, 0xFFFFC24B},
            {0xFF14B8A6, 0xFF2563EB},
            {0xFFEF3E7B, 0xFF7C3AED},
    };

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
        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { rebuild(h.getSurfaceFrame().width()); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { rebuild(w); }
            @Override public void surfaceDestroyed(SurfaceHolder h) { }
        });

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
        if (Math.abs(vel) > 30f) {
            scroll += vel / 60f;
            vel *= 0.94f;
            draggingPage = true;
        } else if (Math.abs(vel) > 0f) {
            vel = 0f;
        }
        clampScroll();
        if (scroll != drawnScroll) {
            drawPage();
            drawnScroll = scroll;
            needShot = true;
        }
        if (needShot) {
            needShot = false;
            backdrop.refresh();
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
                    panelX = e.getX() - grabX;
                    panelY = e.getY() - grabY;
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

    private void layoutPanel() {
        if (panelW > screenW) panelW = screenW;
        if (panelH > screenH) panelH = screenH;
        if (panelX < 0) panelX = 0;
        if (panelY < 0) panelY = 0;
        if (panelX + panelW > screenW) panelX = screenW - panelW;
        if (panelY + panelH > screenH) panelY = screenH - panelH;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        lp.width = panelW;
        lp.height = panelH;
        lp.leftMargin = Math.round(panelX);
        lp.topMargin = Math.round(panelY);
        panel.setLayoutParams(lp);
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
                {10, 8, 9, 27, 30, 12, 34, 40, 40, 100, 54},    // строка адреса
                {11, 11, 9, 32, 25, 12, 32, 40, 40, 92, 64},     // панель кнопок
                {11, 10, 9, 28, 20, 10, 28, 50, 40, 86, 112},    // карточка меню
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
        add(P, "Панель не рисует размытие по картинке, которую видит окно: страница живёт в отдельной поверхности, и снять её можно только через PixelCopy. Снимок приходит вполовину меньше — под морозом разницы не видно, а читать вчетверо меньше.", 0);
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
                    p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                    b.lines = wrap(b.text, p, maxW);
                    b.h = b.lines.length * 38 * d;
                    break;
                case H2:
                    p.setTextSize(21 * d);
                    p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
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
        int vh = page.getHeight();
        float max = Math.max(0, contentH - vh);
        if (scroll < 0) scroll = 0;
        if (scroll > max) scroll = max;
    }

    private void drawPage() {
        SurfaceHolder h = page.getHolder();
        if (h.getSurface() == null || !h.getSurface().isValid()) return;
        Canvas c = null;
        try {
            c = h.lockCanvas();
            if (c == null) return;
            int w = c.getWidth();
            float pad = 22 * d;
            c.drawColor(0xFFF7F8FA);
            c.save();
            c.translate(0, -scroll);

            for (Block b : blocks) {
                if (b.y + b.h < scroll - 200 || b.y > scroll + c.getHeight() + 200) continue;
                switch (b.kind) {
                    case H1:
                        textPaint.setTextSize(30 * d);
                        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                        textPaint.setColor(0xFF121316);
                        drawLines(c, b, pad, 0);
                        break;
                    case H2:
                        textPaint.setTextSize(21 * d);
                        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                        textPaint.setColor(0xFF121316);
                        drawLines(c, b, pad, 0);
                        break;
                    case P:
                        textPaint.setTextSize(15 * d);
                        textPaint.setTypeface(Typeface.DEFAULT);
                        textPaint.setColor(0xFF3A3D42);
                        drawLines(c, b, pad, 0);
                        break;
                    case CAPTION:
                        textPaint.setTextSize(12 * d);
                        textPaint.setTypeface(Typeface.DEFAULT);
                        textPaint.setColor(0xFF8A8F98);
                        drawLines(c, b, pad, 0);
                        break;
                    case PHOTO:
                        drawPhoto(c, b, pad, w);
                        break;
                }
            }
            c.restore();
        } finally {
            if (c != null) h.unlockCanvasAndPost(c);
        }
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
