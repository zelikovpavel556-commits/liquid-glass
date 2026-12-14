package com.zerkinl.board;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zerkinl.glass.GlassBackdrop;
import com.zerkinl.glass.GlassView;

import java.util.List;

/**
 * Экран настроек: две кнопки и клавиатура внизу, чтобы было видно, что
 * включаешь.
 *
 * <p>Включить клавиатуру за человека нельзя — Android разрешает это только
 * через свои настройки, поэтому экран ведёт туда и показывает, включена ли она
 * уже.
 */
public class SetupActivity extends Activity {

    private static final int DIM = 0xB4C2D6;
    private static final int FAINT = 0x8AA0B6D0;

    private static final int BG = 0xFF0B1120;

    private float d;
    private int statusBar;
    private DecorView decor;
    private FrameLayout cardPanel;
    private GlassView cardGlass;
    private GlassBackdrop cardShot;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        GlassView.enabled = true;
        d = getResources().getDisplayMetrics().density;
        int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        statusBar = sbId > 0 ? getResources().getDimensionPixelSize(sbId)
                : Math.round(24 * d);

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);

        decor = new DecorView(this);
        root.addView(decor, match());

        buildCard(root);

        // клавиатура внизу: уменьшенная, без ввода
        Deck preview = new Deck(this, true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.leftMargin = lp.rightMargin = Math.round(10 * d);
        lp.bottomMargin = Math.round(14 * d);
        root.addView(preview, lp);

        // карта не должна наезжать на клавиатуру: если места мало, предпросмотр
        // убираем — кнопки важнее
        preview.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                if (t <= 0) return;
                boolean overlap = cardPanel.getBottom() > t;
                int want = overlap ? View.GONE : View.VISIBLE;
                if (v.getVisibility() != want) {
                    v.setVisibility(want);
                    cardPanel.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (cardShot != null) cardShot.refresh();
                        }
                    }, 120);
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
        if (cardShot != null) cardShot.refresh();
    }

    private void buildCard(FrameLayout root) {
        cardPanel = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP;
        lp.topMargin = statusBar + Math.round(14 * d);
        lp.leftMargin = lp.rightMargin = Math.round(14 * d);
        root.addView(cardPanel, lp);

        if (GlassView.supported(this)) {
            cardGlass = new GlassView(this);
            cardGlass.setRadius(30 * d);
            cardGlass.setBlur(20 * d);
            cardGlass.setLip(11 * d);
            cardGlass.setBevel(24 * d);
            cardGlass.setRefract(13 * d);
            cardGlass.setLens(0.020f);
            cardGlass.setLiquid(0.030f);
            cardGlass.setHalo(0.85f);
            cardGlass.setChroma(0.015f);
            cardGlass.setClarity(0.32f);
            cardGlass.setShadow(0.5f);
            cardGlass.setTint(Color.argb(50, 10, 18, 38));
            cardPanel.addView(cardGlass, match());
        } else {
            cardGlass = null;
            View scrim = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xE6111A2C);
            g.setCornerRadius(30 * d);
            scrim.setBackground(g);
            cardPanel.addView(scrim, match());
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Math.round(24 * d), Math.round(26 * d),
                Math.round(24 * d), Math.round(22 * d));
        cardPanel.addView(col, match());

        TextView overline = new TextView(this);
        overline.setText("ЖИДКОЕ СТЕКЛО");
        overline.setTextSize(10);
        overline.setLetterSpacing(0.2f);
        overline.setTextColor(FAINT);
        col.addView(overline);

        TextView title = new TextView(this);
        title.setText("Клавиатура");
        title.setTextSize(28);
        title.setTextColor(0xFFF4F8FF);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Math.round(6 * d);
        col.addView(title, tlp);

        TextView sub = new TextView(this);
        sub.setText("ЙЦУКЕН и английская, цифры и знаки. Клавиши — стеклянные "
                + "чипы на одной плите: она преломляет фон, а не рисует его.");
        sub.setTextSize(12.5f);
        sub.setTextColor(DIM);
        sub.setLineSpacing(4 * d, 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(10 * d);
        col.addView(sub, slp);

        TextView enable = button("Включить клавиатуру", true);
        enable.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
                } catch (Throwable ignored) {
                    pick();
                }
            }
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(50 * d));
        elp.topMargin = Math.round(20 * d);
        col.addView(enable, elp);

        TextView choose = button("Выбрать клавиатуру", false);
        choose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pick(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(50 * d));
        clp.topMargin = Math.round(10 * d);
        col.addView(choose, clp);

        status = new TextView(this);
        status.setTextSize(11.5f);
        status.setTextColor(FAINT);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = Math.round(12 * d);
        col.addView(status, stlp);

        // текст состояния бывает в две строки — карта от этого меняет высоту,
        // и снимок стекла надо взять заново
        cardPanel.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private int lastW, lastH;

            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                final int w = r - l, h = b - t;
                if (w == lastW && h == lastH) return;
                lastW = w;
                lastH = h;
                if (cardShot != null) cardPanel.post(new Runnable() {
                    @Override public void run() {
                        if (cardShot != null) cardShot.refresh();
                    }
                });
            }
        });
    }

    /** Кнопка: заливка зависит от важности, обводка у обеих одна. */
    private TextView button(String text, boolean primary) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(16);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setGravity(Gravity.CENTER);
        v.setTextColor(primary ? 0xFFFFFFFF : 0xE6EAF4);
        v.setClickable(true);
        v.setFocusable(true);

        GradientDrawable g = new GradientDrawable();
        g.setColor(primary ? 0xCC4C6BFF : 0x1FFFFFFF);
        g.setCornerRadius(17 * d);
        g.setStroke(Math.max(1, Math.round(d)), primary ? 0x66FFFFFF : 0x2EFFFFFF);
        v.setBackground(g);

        // отклик на касание: в оболочке с прозрачным окном стандартной волны нет
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                        return false;
                    case android.view.MotionEvent.ACTION_CANCEL:
                    case android.view.MotionEvent.ACTION_UP:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        return false;
                    default:
                        return false;
                }
            }
        });
        return v;
    }

    private void pick() {
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im == null) return;
        try {
            im.showInputMethodPicker();
        } catch (Throwable t) {
            // некоторые оболочки запрещают вызывать выбор оттуда — тогда остаются
            // системные настройки
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (Throwable ignored) {
                // ничего не остаётся, человек зайдёт сам
            }
        }
    }

    /** Включена ли клавиатура и выбрана ли она сейчас. */
    private void updateStatus() {
        if (status == null) return;
        boolean enabled = false, current = false;
        try {
            InputMethodManager im = (InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) {
                List<InputMethodInfo> list = im.getEnabledInputMethodList();
                for (InputMethodInfo info : list) {
                    if (getPackageName().equals(info.getPackageName())) {
                        enabled = true;
                        break;
                    }
                }
                String id = Settings.Secure.getString(getContentResolver(),
                        Settings.Secure.DEFAULT_INPUT_METHOD);
                current = id != null && id.startsWith(getPackageName() + "/");
            }
        } catch (Throwable ignored) {
            // не смогли прочитать — не повод падать
        }

        if (current) {
            status.setText("Клавиатура включена и выбрана. Откройте любое поле ввода.");
            status.setTextColor(0xFF7FE0B4);
        } else if (enabled) {
            status.setText("Включена, но не выбрана. Нажмите «Выбрать клавиатуру» "
                    + "или переключите раскладку на панели уведомлений.");
            status.setTextColor(DIM);
        } else {
            status.setText("Пока выключена. «Включить клавиатуру» → «Стекло» в списке.");
            status.setTextColor(FAINT);
        }
    }

    @Override
    protected void onPostCreate(Bundle b) {
        super.onPostCreate(b);
        cardPanel.post(new Runnable() {
            @Override public void run() {
                if (cardGlass == null || cardShot != null) return;
                cardShot = new GlassBackdrop(cardPanel, cardGlass)
                        .pad(Math.round(14 * d))
                        .fallback(BG)
                        .content(decor);
                cardShot.refresh();
            }
        });
    }

    private static ViewGroup.LayoutParams match() {
        return new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
