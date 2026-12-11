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
    /** прокрутка: строк бывает больше, чем помещается */
    private float offset, touchY, startOffset, contentH;
    private boolean moved;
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

        c.save();
        c.translate(0, -offset);

        float y = 6 * d;

        // «моё местоположение» — всегда первым
        y = row(c, y, w, "◎  Моё местоположение", "по GPS телефона",
                isMeCurrent() ? "✓" : "", ME, -1, isMeCurrent(), false);

        y = section(c, y, w, "СОХРАНЁННЫЕ");
        for (int i = 0; i < saved.size(); i++) {
            final Cities.City city = saved.get(i);
            final boolean cur = i == current;
            y = row(c, y, w, city.title(), city.me ? "координаты телефона" : "",
                    cur ? "✓" : "×", SAVED, i, cur, !cur);
        }

        if (!found.isEmpty()) {
            y = section(c, y, w, "НАЙДЕНО");
            for (int i = 0; i < found.size(); i++) {
                final Cities.City city = found.get(i);
                y = row(c, y, w, city.name, city.country, "+", FOUND, i, false, false);
            }
        } else if (saved.size() == 0) {
            p.setTextAlign(Paint.Align.LEFT);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(12 * d);
            p.setColor(FAINT);
            c.drawText("Введите название — найдём координаты", 2 * d, y + 16 * d, p);
        }

        contentH = y + 10 * d;
        c.restore();
        if (offset > maxOffset()) {
            offset = maxOffset();
            invalidate();
        }
    }

    private float maxOffset() {
        return Math.max(0f, contentH - getHeight());
    }

    /**
     * Одна строка. У сохранённого города справа «×», и она же снимается, но у
     * текущего там стоит «✓» — удалять текущий нечего.
     */
    private float row(Canvas c, float top, float w, String title, String sub,
                      String right, int kind, int id, boolean active, boolean remove) {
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
            p.setTextSize(remove ? 17 * d : 14 * d);
            p.setColor(remove ? FAINT : OK);
            final float rx = w - 16 * d;
            c.drawText(right, rx, top + h / 2f + 5 * d, p);
        }

        // название выбирает город, крестик справа — отдельная цель и проверяется
        // первой, потому что добавлен последним
        add(0, top - 2 * d, w, top + h, kind, id);
        if (remove) {
            final float rx = w - 16 * d;
            add(rx - 22 * d, top - 2 * d, rx + 16 * d, top + h, REMOVE, id);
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
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchY = e.getY();
                startOffset = offset;
                moved = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dy = e.getY() - touchY;
                if (!moved && Math.abs(dy) > 6 * d) moved = true;
                if (moved) {
                    offset = Math.max(0f, Math.min(maxOffset(), startOffset - dy));
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (moved) return true;
                final float x = e.getX(), y = e.getY() + offset;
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
            default:
                return true;
        }
    }
}
