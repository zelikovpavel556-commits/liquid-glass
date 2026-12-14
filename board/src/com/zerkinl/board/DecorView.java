package com.zerkinl.board;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * То, что лежит за клавишами: тёмный градиент и цветные пятна.
 *
 * <p>Это не украшение ради украшения. Стекло может преломлять только то, что
 * под ним нарисовано, а под клавиатурой чужая программа — её не снять. Поэтому
 * фон клавиатуры свой: пятна дают морозу цвет, а кромке плиты — что гнуть.
 */
final class DecorView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();

    private Shader bg, violet, cyan, blue;
    private int w, h;
    private float radius;

    DecorView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    /** Скругление: то же, что у стекла, иначе из-под него торчали бы углы. */
    void setRadius(float px) {
        radius = px;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
        if (w <= 0 || h <= 0) return;

        bg = new LinearGradient(0, 0, 0, h,
                0xFF1B2440, 0xFF080C18, Shader.TileMode.CLAMP);
        violet = new RadialGradient(w * 0.16f, h * 1.02f, w * 0.62f,
                new int[]{0x776C5CE7, 0x226C5CE7, 0x006C5CE7},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        cyan = new RadialGradient(w * 0.88f, h * 0.10f, w * 0.52f,
                new int[]{0x6622D3EE, 0x1722D3EE, 0x0022D3EE},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        blue = new RadialGradient(w * 0.52f, h * 0.62f, w * 0.58f,
                new int[]{0x553B82F6, 0x153B82F6, 0x003B82F6},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (w <= 0 || h <= 0) return;

        c.save();
        if (radius > 0) {
            clip.reset();
            clip.addRoundRect(0, 0, w, h, radius, radius, Path.Direction.CW);
            c.clipPath(clip);
        }

        p.setShader(bg);
        c.drawRect(0, 0, w, h, p);

        p.setShader(violet);
        c.drawRect(0, 0, w, h, p);
        p.setShader(cyan);
        c.drawRect(0, 0, w, h, p);
        p.setShader(blue);
        c.drawRect(0, 0, w, h, p);

        // три мелких блика: под морозом они читаются как огни за стеклом
        p.setShader(null);
        p.setColor(0x1FFFFFFF);
        c.drawCircle(w * 0.26f, h * 0.32f, w * 0.05f, p);
        c.drawCircle(w * 0.72f, h * 0.74f, w * 0.035f, p);
        p.setColor(0x14FFFFFF);
        c.drawCircle(w * 0.58f, h * 0.18f, w * 0.07f, p);

        c.restore();
    }
}
