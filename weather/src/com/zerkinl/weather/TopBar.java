package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Стеклянная пилюля сверху: город, стрелки между сохранёнными городами и
 * кнопка обновления.
 *
 * <p>Это первая стеклянная плита на экране, и она специально тонкая: кромка у
 * пилюли узкая, поэтому облака, проплывающие за ней, гнутся заметно.
 */
final class TopBar extends View {

    interface Listener {
        void onCity();
        void onRefresh();
        void onPrev();
        void onNext();
    }

    private static final int WHITE = 0xFFF6F9FF;
    private static final int DIM = 0xB8C6DA;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cityHit = new RectF();
    private final RectF refreshHit = new RectF();
    private final RectF prevHit = new RectF();
    private final RectF nextHit = new RectF();

    private String city = "";
    private boolean me;
    private int pages = 1, index;
    private String status = "";
    private Listener listener;

    TopBar(Context c) {
        super(c);
        setClickable(true);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setCity(String name, boolean isMe) {
        city = name;
        me = isMe;
        invalidate();
    }

    void setPages(int count, int at) {
        pages = Math.max(1, count);
        index = at;
        invalidate();
    }

    /** «обновлено 14:32», «нет сети», «ищем город…» */
    void setStatus(String s) {
        status = s == null ? "" : s;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        final float w = getWidth();
        final float h = getHeight();
        final float d = getResources().getDisplayMetrics().density;
        if (w <= 0 || h <= 0) return;

        final float cy = h / 2f;

        // город по центру, со стрелками по бокам, если городов больше одного
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(16 * d);
        String name = city.length() > 0 ? (me ? "◎ " + city : city) : "Погода";
        final float tw = p.measureText(name);
        final float tx = (w - tw) / 2f;

        p.setColor(WHITE);
        c.drawText(name, tx, cy + 6 * d, p);
        cityHit.set(tx - 12 * d, 0, tx + tw + 12 * d, h);

        if (pages > 1) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(20 * d);
            p.setColor(index > 0 ? 0xE6FFFFFF : 0x3DFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("‹", tx - 18 * d, cy + 7 * d, p);
            p.setColor(index < pages - 1 ? 0xE6FFFFFF : 0x3DFFFFFF);
            c.drawText("›", tx + tw + 18 * d, cy + 7 * d, p);
            prevHit.set(tx - 36 * d, 0, tx - 4 * d, h);
            nextHit.set(tx + tw + 4 * d, 0, tx + tw + 36 * d, h);
        } else {
            prevHit.setEmpty();
            nextHit.setEmpty();
        }

        // обновление: круг справа
        final float bx = w - 26 * d;
        p.setColor(0x22FFFFFF);
        c.drawCircle(bx, cy, 17 * d, p);
        p.setColor(0xE6FFFFFF);
        p.setTextSize(15 * d);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("⟳", bx, cy + 5.5f * d, p);
        refreshHit.set(bx - 22 * d, cy - 22 * d, bx + 22 * d, cy + 22 * d);

        // состояние — мелко внизу, только когда оно есть
        if (status.length() > 0) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(9.5f * d);
            p.setColor(DIM);
            c.drawText(status, w / 2f, h - 4 * d, p);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        final float x = e.getX(), y = e.getY();
        if (refreshHit.contains(x, y)) {
            if (listener != null) listener.onRefresh();
        } else if (prevHit.contains(x, y)) {
            if (listener != null) listener.onPrev();
        } else if (nextHit.contains(x, y)) {
            if (listener != null) listener.onNext();
        } else if (cityHit.contains(x, y)) {
            if (listener != null) listener.onCity();
        }
        return true;
    }
}
