package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/**
 * Главная стеклянная карта: температура, состояние, диапазон дня и четыре
 * мелочи внизу.
 *
 * <p>Она висит над небом, а не прижата к краю, поэтому её кромка пересекает и
 * облака, и силуэт города: преломление тут видно лучше всего.
 */
final class CurrentCard extends View {

    private static final int WHITE = 0xFFF7FAFF;
    private static final int DIM = 0xC4D0E0;
    private static final int FAINT = 0x86A0B8D4;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private WeatherData data;

    CurrentCard(Context c) {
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

        final float cx = w / 2f;

        // температура — самое крупное, что есть на экране
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        p.setColor(WHITE);
        p.setTextSize(86 * d);
        c.drawText(data != null ? data.tempText() : "—", cx, 94 * d, p);

        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextSize(15 * d);
        p.setColor(0xE3EBF7);
        c.drawText(data != null ? Wmo.text(data.code) : "загрузка…", cx, 120 * d, p);

        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(12 * d);
        p.setColor(DIM);
        c.drawText(data != null ? data.rangeText() : "", cx, 139 * d, p);

        // тонкая линия и четыре подписи: ветер, влажность, восход, закат
        p.setColor(0x1FFFFFFF);
        c.drawRect(20 * d, 151 * d, w - 20 * d, 152 * d, p);

        final String[] label = {"ВЕТЕР", "ВЛАЖНОСТЬ", "ВОСХОД", "ЗАКАТ"};
        final String[] value = {
                data != null ? Math.round(data.wind) + " м/с" : "—",
                data != null ? data.humidity + "%" : "—",
                data != null && data.sunrise.length() > 0 ? data.sunrise : "—",
                data != null && data.sunset.length() > 0 ? data.sunset : "—",
        };
        final float colW = (w - 40 * d) / 4f;
        for (int i = 0; i < 4; i++) {
            final float x = 20 * d + colW * (i + 0.5f);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(9 * d);
            p.setColor(FAINT);
            c.drawText(label[i], x, 168 * d, p);

            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.setTextSize(13 * d);
            p.setColor(WHITE);
            c.drawText(value[i], x, 185 * d, p);
        }
    }
}
