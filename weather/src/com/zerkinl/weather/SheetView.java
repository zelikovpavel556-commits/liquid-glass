package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/**
 * Содержимое нижней стеклянной шторки: по часам и на неделю.
 *
 * <p>Всё нарисовано одним {@code onDraw}: строки не нужно измерять и
 * перекладывать, а высота строки сама подстраивается под высоту шторки. Заодно
 * это ровно то, что снимает движок.
 */
final class SheetView extends View {

    private static final int WHITE = 0xFFF4F7FF;
    private static final int DIM = 0xC7D2E1;
    private static final int FAINT = 0x8A9CB4CC;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private WeatherData data;

    SheetView(Context c) {
        super(c);
    }

    void setData(WeatherData w) {
        data = w;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        final float d = getResources().getDisplayMetrics().density;
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) return;

        final float left = 24 * d;
        final float right = w - 24 * d;
        final float top = 22 * d;

        if (data == null) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(13 * d);
            p.setColor(FAINT);
            c.drawText("Загрузка погоды…", w / 2f, h / 2f, p);
            return;
        }

        // --- по часам --------------------------------------------------------
        p.setTypeface(Typeface.DEFAULT);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(9.5f * d);
        p.setColor(FAINT);
        c.drawText("ПО ЧАСАМ", left, top + 9 * d, p);

        final float hourlyTop = top + 18 * d;
        final int n = Math.max(1, data.hourCount);
        final float colW = (right - left) / n;
        p.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < n; i++) {
            final float cx = left + colW * (i + 0.5f);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(10.5f * d);
            p.setColor(DIM);
            c.drawText(data.hourLabel[i], cx, hourlyTop + 11 * d, p);

            p.setTextSize(17 * d);
            p.setColor(WHITE);
            c.drawText(Wmo.icon(data.hourCode[i], data.hourDay(i)), cx, hourlyTop + 36 * d, p);

            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.setTextSize(14 * d);
            p.setColor(WHITE);
            c.drawText(Math.round(data.hourTemp[i]) + "°", cx, hourlyTop + 58 * d, p);
        }

        // --- разделитель -----------------------------------------------------
        final float divY = hourlyTop + 70 * d;
        p.setColor(0x1FFFFFFF);
        c.drawRect(left, divY, right, divY + 1, p);

        // --- на неделю -------------------------------------------------------
        final float dailyTop = divY + 8 * d;
        final float dailyBottom = h - 18 * d;
        final int days = Math.max(1, data.dayCount);
        final float rowH = Math.max(24 * d, (dailyBottom - dailyTop) / days);

        float wMin = Float.MAX_VALUE, wMax = -Float.MAX_VALUE;
        for (int i = 0; i < data.dayCount; i++) {
            wMin = Math.min(wMin, data.dayMin[i]);
            wMax = Math.max(wMax, data.dayMax[i]);
        }
        if (data.dayCount == 0) {
            wMin = -10;
            wMax = 10;
        }
        if (wMax - wMin < 1f) wMax = wMin + 1f;

        final float span = right - left;
        for (int i = 0; i < data.dayCount && i < days; i++) {
            final float cy = dailyTop + rowH * (i + 0.5f);

            p.setTypeface(i == 0
                    ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(13 * d);
            p.setColor(i == 0 ? WHITE : DIM);
            c.drawText(data.dayLabel[i], left, cy + 5 * d, p);

            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(15 * d);
            p.setColor(WHITE);
            c.drawText(Wmo.icon(data.dayCode[i], true), left + 0.30f * span, cy + 5 * d, p);

            p.setTextAlign(Paint.Align.RIGHT);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(12.5f * d);
            p.setColor(0x9FB0C6);
            c.drawText(Math.round(data.dayMin[i]) + "°", left + 0.47f * span, cy + 5 * d, p);

            // полоска диапазона: где этот день относительно всей недели
            final float bx0 = left + 0.52f * span;
            final float bx1 = right - 0.11f * span;
            p.setColor(0x1FFFFFFF);
            c.drawRoundRect(bx0, cy - 1.5f * d, bx1, cy + 1.5f * d, 2 * d, 2 * d, p);

            final float a = (data.dayMin[i] - wMin) / (wMax - wMin);
            final float b = (data.dayMax[i] - wMin) / (wMax - wMin);
            final float x0 = bx0 + a * (bx1 - bx0);
            final float x1 = bx0 + b * (bx1 - bx0);
            p.setColor(tempColor((data.dayMin[i] + data.dayMax[i]) * 0.5f));
            c.drawRoundRect(x0, cy - 1.5f * d, Math.max(x0 + 2.5f * d, x1),
                    cy + 1.5f * d, 2 * d, 2 * d, p);

            p.setTextAlign(Paint.Align.RIGHT);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.setColor(WHITE);
            c.drawText(Math.round(data.dayMax[i]) + "°", right, cy + 5 * d, p);
        }
    }

    /** Холодно — синий, тепло — тёплый: полоска читается без легенды. */
    private static int tempColor(float tC) {
        float k = Math.max(0f, Math.min(1f, (tC + 20f) / 50f));
        int r = (int) (0x6F + (0xFF - 0x6F) * k);
        int g = (int) (0xB6 + (0xB0 - 0xB6) * k);
        int b = (int) (0xFF + (0x6B - 0xFF) * k);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
