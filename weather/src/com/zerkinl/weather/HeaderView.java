package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Верх экрана: город, температура, состояние, максимум/минимум и кнопка
 * обновления. Всё нарисовано одним {@code onDraw} — лишние View здесь ни к чему,
 * а так текст не участвует в разметке вообще.
 */
final class HeaderView extends View {

    interface Listener {
        void onCity();
        void onRefresh();
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cityHit = new RectF();
    private final RectF refreshHit = new RectF();

    private WeatherData data;
    private String status = "";
    private Listener listener;

    HeaderView(Context c) {
        super(c);
        setClickable(true);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setData(WeatherData w) {
        data = w;
        invalidate();
    }

    /** «обновлено 14:32» или «нет сети» */
    void setStatus(String s) {
        status = s == null ? "" : s;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        final float w = getWidth();
        final float d = getResources().getDisplayMetrics().density;
        final float cx = w / 2f;
        final float top = 14 * d;

        p.setTypeface(Typeface.DEFAULT);
        p.setTextAlign(Paint.Align.CENTER);

        // город — по нему тап
        p.setColor(0xE6FFFFFF);
        p.setTextSize(17 * d);
        String city = data != null && data.city.length() > 0 ? data.city : "Погода";
        c.drawText(city, cx, top + 18 * d, p);
        cityHit.set(0, 0, w, top + 34 * d);

        // температура
        p.setColor(0xFFFFFFFF);
        p.setTextSize(84 * d);
        p.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        float tempY = top + 18 * d + 92 * d;
        c.drawText(data != null ? data.tempText() : "—", cx, tempY, p);

        // состояние и диапазон
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(16 * d);
        p.setColor(0xE0FFFFFF);
        String cond = data != null ? Wmo.text(data.code) : "Загрузка…";
        c.drawText(cond, cx, tempY + 26 * d, p);

        p.setTextSize(12 * d);
        p.setColor(0xA6FFFFFF);
        String range = data != null ? data.rangeText() : "";
        if (range.length() > 0) c.drawText(range, cx, tempY + 48 * d, p);

        if (status.length() > 0) {
            p.setTextSize(11 * d);
            p.setColor(0x8CFFFFFF);
            c.drawText(status, cx, tempY + 66 * d, p);
        }

        // обновление: круглая кнопка справа сверху
        final float bx = w - 34 * d;
        final float by = top + 18 * d;
        p.setColor(0x24FFFFFF);
        c.drawCircle(bx, by, 18 * d, p);
        p.setColor(0xE6FFFFFF);
        p.setTextSize(16 * d);
        c.drawText("⟳", bx, by + 6 * d, p);
        refreshHit.set(bx - 24 * d, by - 24 * d, bx + 24 * d, by + 24 * d);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            float x = e.getX(), y = e.getY();
            if (refreshHit.contains(x, y)) {
                if (listener != null) listener.onRefresh();
                return true;
            }
            if (cityHit.contains(x, y)) {
                if (listener != null) listener.onCity();
                return true;
            }
        }
        return true;
    }
}
