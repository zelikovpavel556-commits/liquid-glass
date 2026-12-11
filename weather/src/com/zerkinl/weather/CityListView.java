package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Список городов внутри стеклянной шторки: «моё местоположение», сохранённые и
 * найденные.
 *
 * <p>Нарисован вручную, как и остальные списки здесь: строк немного, прокрутка
 * не нужна, а так над стеклом нет ни одного лишнего слоя.
 */
final class CityListView extends View {

    interface Listener {
        void onMe();
        void onSaved(int index);
        void onRemove(int index);
        void onFound(int index);
    }

    private static final int WHITE = 0xFFF2F6FF;
    private static final int SUB = 0x9FB2C9E4;
    private static final int FAINT = 0x8AA4BAD4;
    private static final int OK = 0xFF7FE0B4;

    private static final int ME = 0, SAVED = 1, REMOVE = 2, FOUND = 3;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<RectF> rects = new ArrayList<>();
    private final List<Integer> kinds = new ArrayList<>();
    private final List<Integer> ids = new ArrayList<>();

    private List<Cities.City> saved = new ArrayList<>();
    private List<Cities.City> found = new ArrayList<>();
    private int current;
    private float d;
    private Listener listener;

    CityListView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setData(List<Cities.City> saved, int current, List<Cities.City> found) {
        this.saved = saved;
        this.current = current;
        this.found = found;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        final float w = getWidth();
        if (w <= 0) return;

        rects.clear();
        kinds.clear();
        ids.clear();

        float y = 6 * d;

        // «моё местоположение» — всегда первым
        y = row(c, y, w, "◎  Моё местоположение", "по GPS телефона",
                isMeCurrent() ? "✓" : "", ME, -1, isMeCurrent());

        y = section(c, y, w, "СОХРАНЁННЫЕ");
        for (int i = 0; i < saved.size(); i++) {
            final Cities.City city = saved.get(i);
            final boolean cur = i == current;
            y = row(c, y, w, city.title(), city.me ? "координаты телефона" : "",
                    cur ? "✓" : "×", cur ? SAVED : REMOVE, i, cur);
            if (y > getHeight()) return;
        }

        if (!found.isEmpty()) {
            y = section(c, y, w, "НАЙДЕНО");
            for (int i = 0; i < found.size(); i++) {
                final Cities.City city = found.get(i);
                y = row(c, y, w, city.name, city.country, "+", FOUND, i, false);
                if (y > getHeight()) return;
            }
        } else if (saved.size() == 0) {
            p.setTextAlign(Paint.Align.LEFT);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(12 * d);
            p.setColor(FAINT);
            c.drawText("Введите название — найдём координаты", 2 * d, y + 16 * d, p);
        }
    }

    /**
     * Одна строка. У сохранённого города справа «×», и она же снимается, но у
     * текущего там стоит «✓» — удалять текущий нечего.
     */
    private float row(Canvas c, float top, float w, String title, String sub,
                      String right, int kind, int id, boolean active) {
        final float h = sub.length() > 0 ? 50 * d : 44 * d;

        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(active
                ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
        p.setTextSize(15 * d);
        p.setColor(active ? WHITE : 0xE2EBF7);
        final float ty = sub.length() > 0 ? top + 20 * d : top + 27 * d;
        c.drawText(title, 2 * d, ty, p);

        if (sub.length() > 0) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(11 * d);
            p.setColor(SUB);
            c.drawText(sub, 2 * d, ty + 15 * d, p);
        }

        if (right.length() > 0) {
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(kind == REMOVE ? 17 * d : 14 * d);
            p.setColor(kind == REMOVE ? FAINT : OK);
            final float rx = w - 16 * d;
            c.drawText(right, rx, top + h / 2f + 5 * d, p);

            if (kind == REMOVE) {
                add(rx - 22 * d, top + 6 * d, rx + 16 * d, top + h + 4 * d, REMOVE, id);
            }
        }

        if (kind != REMOVE) {
            add(0, top - 2 * d, w - (right.length() > 0 ? 34 * d : 0), top + h, kind, id);
        }
        return top + h;
    }

    private float section(Canvas c, float top, float w, String text) {
        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(9.5f * d);
        p.setColor(FAINT);
        c.drawText(text, 2 * d, top + 18 * d, p);
        return top + 26 * d;
    }

    private void add(float l, float t, float r, float b, int kind, int id) {
        rects.add(new RectF(l, t, r, b));
        kinds.add(kind);
        ids.add(id);
    }

    private boolean isMeCurrent() {
        return current >= 0 && current < saved.size() && saved.get(current).me;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        final float x = e.getX(), y = e.getY();
        for (int i = rects.size() - 1; i >= 0; i--) {
            if (!rects.get(i).contains(x, y)) continue;
            final int kind = kinds.get(i), id = ids.get(i);
            if (listener == null) return true;
            if (kind == ME) listener.onMe();
            else if (kind == SAVED) listener.onSaved(id);
            else if (kind == REMOVE) listener.onRemove(id);
            else listener.onFound(id);
            return true;
        }
        return true;
    }
}
