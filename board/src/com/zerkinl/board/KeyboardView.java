package com.zerkinl.board;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.util.SparseIntArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Клавиши: сорок с лишним стеклянных чипов над плитой.
 *
 * <p>Рисуются одним {@code onDraw} — ни одной вложенной View, поэтому нажатие
 * не будит разметку. Нажатие срабатывает в момент касания, как в системной
 * клавиатуре: ожидание подъёма пальца делает ввод вязким.
 *
 * <p>Касаний несколько: двумя большими пальцами печатают одновременно, и каждая
 * клавиша живёт своей жизнью.
 */
final class KeyboardView extends View {

    interface Listener {
        void onText(String text);
        void onBackspace();
        void onEnter();
    }

    private static final float ROW_DP = 57f;
    private static final float GAP_DP = 6f;
    private static final float PAD_DP = 8f;
    private static final float RADIUS_DP = 12f;

    private static final int WHITE = 0xFFF2F6FF;
    private static final int SPECIAL = 0xD6E0EF;

    /** Одна клавиша на экране: прямоугольник и что она делает. */
    private static final class Cell {
        final RectF r = new RectF();
        final Key k;

        Cell(Key k) {
            this.k = k;
        }
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final List<Cell> cells = new ArrayList<>();
    private final SparseIntArray pointers = new SparseIntArray();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private List<Key[]> rows = Layouts.page(Layouts.RU);
    private int page = Layouts.RU;
    /** какой буквенный язык вернуть по кнопке «АБВ» */
    private int letters = Layouts.RU;
    private boolean shift, caps;
    private boolean preview;
    private float d;
    private Runnable repeat;
    private Listener listener;

    KeyboardView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, d));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    /** Высота, которую плита просит у сервиса: четыре ряда, зазоры и поля. */
    static float heightDp() {
        return PAD_DP * 2f + ROW_DP * 4f + GAP_DP * 3f;
    }

    void setListener(Listener l) {
        listener = l;
    }

    /** В предпросмотре клавиши только нажимаются: ничего не вводится. */
    void setPreview(boolean on) {
        preview = on;
    }

    /** Язык приходит из подтипа клавиатуры, который выбрала система. */
    void setLanguage(int p) {
        if (!Layouts.isLetters(p) || p == page) return;
        showPage(p);
    }

    /** Сдвиг ставит сервис: он один знает, начало ли это предложения. */
    void setShift(boolean on) {
        if (!Layouts.isLetters(page)) return;
        if (shift == on) return;
        shift = on;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layoutKeys();
    }

    private void layoutKeys() {
        cells.clear();
        final float pad = PAD_DP * d;
        final float gap = GAP_DP * d;
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) return;

        final float rowH = (h - pad * 2f - gap * 3f) / 4f;
        float y = pad;
        for (Key[] row : rows) {
            float total = 0f;
            for (Key k : row) total += k.w;
            final float avail = w - pad * 2f - gap * (row.length - 1);
            float x = pad;
            for (Key k : row) {
                final float kw = total <= 0f ? avail / row.length : avail * k.w / total;
                Cell c = new Cell(k);
                c.r.set(x, y, x + kw, y + rowH);
                cells.add(c);
                x += kw + gap;
            }
            y += rowH + gap;
        }
    }

    private void showPage(int p) {
        page = p;
        if (Layouts.isLetters(p)) letters = p;
        rows = Layouts.page(p);
        shift = false;
        caps = false;
        layoutKeys();
        invalidate();
    }

    // --- отрисовка --------------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        if (cells.isEmpty()) layoutKeys();
        if (cells.isEmpty()) return;

        for (int i = 0; i < cells.size(); i++) {
            drawChip(c, cells.get(i), isDown(i));
        }
    }

    private boolean isDown(int index) {
        for (int i = 0; i < pointers.size(); i++) {
            if (pointers.valueAt(i) == index) return true;
        }
        return false;
    }

    private void drawChip(Canvas c, Cell cell, boolean down) {
        final Key k = cell.k;
        final float r = RADIUS_DP * d;
        final boolean special = k.kind != Key.CH;
        final boolean accent = k.kind == Key.ENTER;

        final RectF box = cell.r;
        final float dx = down ? 0.7f * d : 0f;
        final float L = box.left + dx, T = box.top + dx;
        final float R = box.right - dx, B = box.bottom - dx;

        // тело: полупрозрачное, поэтому под ним видно мороз плиты
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(accent ? (down ? 0x7A6E9CFF : 0x5C568BFF)
                : (down ? 0x3DFFFFFF : (special ? 0x17FFFFFF : 0x1FFFFFFF)));
        c.drawRoundRect(L, T, R, B, r, r, fill);

        // верхняя половина светлее: это и есть «стеклянность» чипа
        fill.setColor(down ? 0x14FFFFFF : 0x12FFFFFF);
        c.drawRoundRect(L, T, R, T + (B - T) * 0.46f, r, r, fill);

        stroke.setColor(accent ? 0x59FFFFFF : 0x24FFFFFF);
        c.drawRoundRect(L, T, R, B, r, r, stroke);

        final String label = label(k);
        if (label.length() > 0) {
            text.setTypeface(Typeface.create("sans-serif",
                    k.kind == Key.CH ? Typeface.NORMAL : Typeface.NORMAL));
            text.setTextSize((k.kind == Key.SPACE ? 10.5f : k.kind == Key.CH ? 20f : 15f) * d);
            text.setColor(accent ? 0xFFFFFFFF : (special ? SPECIAL : WHITE));
            if (k.kind == Key.SPACE) text.setColor(0x66FFFFFF);
            final float cy = (T + B) / 2f - (text.ascent() + text.descent()) / 2f;
            c.drawText(label, (L + R) / 2f, cy, text);
        }
    }

    private String label(Key k) {
        switch (k.kind) {
            case Key.CH:
                return shift || caps ? k.label.toUpperCase(new Locale("ru", "RU")) : k.label;
            case Key.SHIFT:
                return caps ? "⇪" : "⇧";
            case Key.BACK:
                return "⌫";
            case Key.ENTER:
                return "⏎";
            case Key.LANG:
                return letters == Layouts.EN ? "EN" : "РУ";
            case Key.SPACE:
                return "пробел";
            default:
                return k.label;
        }
    }

    // --- касания ----------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                final int i = e.getActionIndex();
                final int id = e.getPointerId(i);
                final int hit = hit(e.getX(i), e.getY(i));
                if (hit < 0) return true;
                pointers.put(id, hit);
                press(hit);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                final int i = e.getActionIndex();
                final int id = e.getPointerId(i);
                final int hit = pointers.get(id, -1);
                pointers.delete(id);
                if (hit >= 0 && hit < cells.size()
                        && cells.get(hit).k.kind == Key.BACK) {
                    stopRepeat();
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                pointers.clear();
                stopRepeat();
                invalidate();
                return true;
            }
            default:
                return true;
        }
    }

    private int hit(float x, float y) {
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i).r.contains(x, y)) return i;
        }
        return -1;
    }

    private void press(int index) {
        final Key k = cells.get(index).k;
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        invalidate();

        switch (k.kind) {
            case Key.CH:
                if (preview) return;
                commit(k.label);
                if (!caps) shift = false;
                return;
            case Key.SHIFT:
                if (caps) {
                    caps = false;
                    shift = false;
                } else if (shift) {
                    caps = true;
                } else {
                    shift = true;
                }
                invalidate();
                return;
            case Key.BACK:
                if (preview) return;
                if (listener != null) listener.onBackspace();
                startRepeat();
                return;
            case Key.ENTER:
                if (preview) return;
                if (listener != null) listener.onEnter();
                return;
            case Key.SPACE:
                if (preview) return;
                commit(" ");
                return;
            case Key.LANG:
                showPage(letters == Layouts.RU ? Layouts.EN : Layouts.RU);
                return;
            case Key.NUM:
                showPage(Layouts.SYM);
                return;
            case Key.ABC:
                showPage(letters);
                return;
            case Key.PAGE:
                showPage(page == Layouts.SYM ? Layouts.SYM2 : Layouts.SYM);
                return;
            default:
        }
    }

    private void commit(String s) {
        if (listener != null) listener.onText(s);
    }

    private void startRepeat() {
        stopRepeat();
        repeat = new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onBackspace();
                ui.postDelayed(this, 55);
            }
        };
        ui.postDelayed(repeat, 380);
    }

    private void stopRepeat() {
        if (repeat != null) {
            ui.removeCallbacks(repeat);
            repeat = null;
        }
    }

    /** Клавиатуру закрыли — не оставлять за собой повтор стирания. */
    void stopAll() {
        pointers.clear();
        stopRepeat();
        invalidate();
    }
}
